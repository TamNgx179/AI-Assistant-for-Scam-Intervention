import { QueryClient } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, expect, it } from 'vitest';
import { App } from '../App';
import type { Appeal } from '../api/review';
import { setAccessToken } from '../api/client';
import { resetSession } from '../session/session';
import { admin, reviewer, fakeServer } from '../test/fakeServer';
import { detail, sample, stamp } from '../test/reviewFixtures';

const DETAIL='/v1/review/transfers/'+sample.id;
const DECIDE=DETAIL+'/appeal/decision';
const complaint: Appeal = {id:'appeal-1',transferId:sample.id,requesterId:'sender',reason:'<b>Tôi đã xác minh người nhận và đề nghị xem xét lại.</b>',
  requestedAt:stamp,status:'PENDING',actorId:null,action:null,decisionReason:null,decidedAt:null,transferVersion:null,
  beforeStatus:null,afterStatus:null,approvalExpiresAt:null,currentStatus:'HELD',holdExpiresAt:'2099-01-01T00:00:00Z'};
function start(role: typeof admin | typeof reviewer=admin,path='/transfers/'+sample.id) {
  resetSession({status:'signedIn',user:role});setAccessToken('test');
  const client=new QueryClient({defaultOptions:{queries:{retry:false},mutations:{retry:false}}});
  render(<App initialPath={path} client={client}/>);return client;
}
beforeEach(()=>resetSession());
it('opens the appeal inbox and navigates to the original transfer safely',async()=>{
  fakeServer().on('GET','/v1/review/appeals?status=PENDING',{status:200,body:[complaint]})
    .on('GET',DETAIL,{status:200,body:detail({appeal:complaint})}).install();
  start(reviewer,'/appeals');
  expect(await screen.findByText(complaint.reason)).toBeInTheDocument();
  await userEvent.click(screen.getByRole('link',{name:'Xem hồ sơ'}));
  expect(await screen.findByRole('heading',{name:'Chi tiết lệnh chuyển'})).toBeInTheDocument();
  expect(await screen.findByText(/Chỉ quản trị viên được cấp quyền/)).toBeInTheDocument();
  expect(screen.queryByRole('button',{name:'Lưu quyết định'})).not.toBeInTheDocument();
});
it('requires reason and explicit confirmation before admin can save, then shows the persisted audit',async()=>{
  let resolved: Appeal | null=null;
  const server=fakeServer().on('GET',DETAIL,()=>({status:200,body:detail({appeal:resolved??complaint})}))
    .on('POST',DECIDE,call=>{
      const body=call.body as {reason:string;action:string};
      resolved={...complaint,status:'RESOLVED',action:body.action,decisionReason:body.reason,actorId:admin.id,
        decidedAt:stamp,transferVersion:2,beforeStatus:'HELD',afterStatus:'HELD',approvalExpiresAt:'2099-01-01T00:00:00Z'};
      return {status:200,body:resolved};
    }).install();
  start();const user=userEvent.setup();
  await user.click(await screen.findByRole('button',{name:'Lưu quyết định'}));
  expect(screen.getByText('Nhập lý do từ 10 đến 500 ký tự.')).toBeInTheDocument();
  expect(server.calls('POST',DECIDE)).toHaveLength(0);
  await user.type(screen.getByLabelText('Lý do và phản hồi cho khách'),'Đã đối chiếu độc lập với người nhận.');
  await user.click(screen.getByRole('checkbox',{name:'Tôi đã đọc hồ sơ và xác nhận quyết định này'}));
  await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  expect(await screen.findByText('Đã lưu quyết định. Khách có thể xem phản hồi trong yêu cầu của mình.')).toBeInTheDocument();
  expect(server.calls('POST',DECIDE)[0].body).toEqual({appealId:'appeal-1',expectedVersion:2,action:'APPROVE',reason:'Đã đối chiếu độc lập với người nhận.'});
  expect(await screen.findByText('Đã đối chiếu độc lập với người nhận.')).toBeInTheDocument();
});
it('keeps an unfinished reason across background refetch and clears confirmation if reason changes',async()=>{
  fakeServer().on('GET',DETAIL,{status:200,body:detail({appeal:complaint})}).install();
  const client=start();const user=userEvent.setup();
  const input=await screen.findByLabelText('Lý do và phản hồi cho khách');
  await user.type(input,'Tôi đang xem xét hồ sơ.');
  await user.click(screen.getByRole('checkbox'));
  await act(async()=>{await client.invalidateQueries({queryKey:['review']});});
  expect(input).toHaveValue('Tôi đang xem xét hồ sơ.');
  await user.type(input,' Thêm thông tin.');
  expect(screen.getByRole('checkbox')).not.toBeChecked();
});
it('handles a conflicting decision without retrying a money-sensitive command',async()=>{
  const server=fakeServer().on('GET',DETAIL,{status:200,body:detail({appeal:complaint})})
    .on('POST',DECIDE,{status:409,body:{code:'APPEAL_ALREADY_RESOLVED'}}).install();
  start();const user=userEvent.setup();
  await user.type(await screen.findByLabelText('Lý do và phản hồi cho khách'),'Đã kiểm tra thông tin khách gửi.');
  await user.selectOptions(screen.getByLabelText('Quyết định xử lý'),'CANCEL');
  await user.click(screen.getByRole('checkbox'));
  await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  expect(await screen.findByRole('alert')).toHaveTextContent('Yêu cầu đã được xử lý');
  expect(server.calls('POST',DECIDE)).toHaveLength(1);
});
it('only permits responding to an expired/final transfer and never offers renewed confirmation',async()=>{
  fakeServer().on('GET',DETAIL,{status:200,body:detail({appeal:{...complaint,currentStatus:'EXPIRED'}})}).install();
  start();
  expect(await screen.findByText(/Lệnh đã kết thúc hoặc hết hạn/)).toBeInTheDocument();
  expect(screen.getByRole('option',{name:'Cho khách xác nhận lại'})).toBeDisabled();
  expect(screen.getByRole('option',{name:'Huỷ lệnh chuyển'})).toBeDisabled();
  expect(screen.getByRole('button',{name:'Lưu quyết định'})).toBeDisabled();
  await userEvent.selectOptions(screen.getByLabelText('Quyết định xử lý'),'REJECT');
  expect(screen.getByRole('button',{name:'Lưu quyết định'})).toBeEnabled();
});
it('does not restore a private complaint after logout while a decision response is pending',async()=>{
  let finish!: (reply:{status:number;body:unknown})=>void;
  fakeServer().on('GET',DETAIL,{status:200,body:detail({appeal:complaint})})
    .on('POST',DECIDE,()=>new Promise(resolve=>{finish=resolve;}))
    .on('POST','/v1/auth/web/logout',{status:204}).install();
  const client=start();const user=userEvent.setup();
  await user.type(await screen.findByLabelText('Lý do và phản hồi cho khách'),'Đã kiểm tra và đồng ý xem xét.');
  await user.click(screen.getByRole('checkbox'));await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  await user.click(screen.getByRole('button',{name:'Đăng xuất'}));
  await screen.findByRole('heading',{name:'Đăng nhập'});
  await act(async()=>{finish({status:200,body:{...complaint,status:'RESOLVED'}});});
  expect(screen.queryByText(complaint.reason)).not.toBeInTheDocument();
  await waitFor(()=>expect(client.getQueryCache().getAll()).toHaveLength(0));
});
