import { QueryClient } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, expect, it } from 'vitest';
import { App } from '../App';
import type { ReviewDecision } from '../api/review';
import { setAccessToken } from '../api/client';
import { resetSession } from '../session/session';
import { admin, reviewer, fakeServer } from '../test/fakeServer';
import { detail, page, sample, stamp } from '../test/reviewFixtures';

const DETAIL='/v1/review/transfers/'+sample.id;
const DECIDE=DETAIL+'/decisions';
const record: ReviewDecision = {id:'decision-1',transferId:sample.id,reason:'<b>Đã kiểm tra độc lập và xác minh người nhận.</b>',
  actorId:admin.id,action:'APPROVE',decidedAt:stamp,transferVersion:2,beforeStatus:'HELD',afterStatus:'HELD',
  approvalExpiresAt:'2099-01-01T00:00:00Z',previousDecisionId:null,provenance:'MANUAL'};
const held = (extra: Parameters<typeof detail>[0]={}) => detail({...extra,current:{...detail().current,expiresAt:'2099-01-01T00:00:00Z',...extra?.current}});
function start(role: typeof admin | typeof reviewer=admin,path='/transfers/'+sample.id) {
  resetSession({status:'signedIn',user:role});setAccessToken('test');
  const client=new QueryClient({defaultOptions:{queries:{retry:false},mutations:{retry:false}}});
  render(<App initialPath={path} client={client}/>);return client;
}
beforeEach(()=>resetSession());
it('redirects old inbox to HELD queue and preserves queue return context without a customer request',async()=>{
  fakeServer().on('GET','/v1/review/transfers?status=HELD',{status:200,body:page()})
    .on('GET',DETAIL,{status:200,body:held()}).install();
  start(reviewer,'/appeals');
  await screen.findByRole('heading',{name:'Hàng chờ kiểm tra'});
  expect(screen.getByLabelText('Trạng thái')).toBeDisabled();
  expect(screen.getByLabelText('Trạng thái')).toHaveValue('HELD');
  await userEvent.click(await screen.findByRole('link',{name:'Xem lệnh '+sample.id}));
  expect(await screen.findByText(/Chỉ quản trị viên được cấp quyền/)).toBeInTheDocument();
  expect(screen.queryByRole('button',{name:'Lưu quyết định'})).not.toBeInTheDocument();
  expect(screen.getByRole('link',{name:'Quay lại danh sách'})).toHaveAttribute('href','/held?status=HELD');
});
it('requires reason and explicit confirmation before admin can save, then shows the persisted audit',async()=>{
  let resolved: ReviewDecision | null=null;
  const server=fakeServer().on('GET',DETAIL,()=>({status:200,body:held({manualReview:{latest:resolved,history:resolved?[resolved]:[],hasMore:false}})}))
    .on('POST',DECIDE,call=>{
      const body=call.body as {reason:string;action:string};
      resolved={...record,action:body.action,reason:body.reason};
      return {status:200,body:resolved};
    }).install();
  start();const user=userEvent.setup();
  await user.click(await screen.findByRole('button',{name:'Lưu quyết định'}));
  expect(screen.getByText('Nhập lý do từ 10 đến 500 ký tự.')).toBeInTheDocument();
  expect(server.calls('POST',DECIDE)).toHaveLength(0);
  await user.type(screen.getByLabelText('Lý do xử lý'),'Đã đối chiếu độc lập với người nhận.');
  await user.click(screen.getByRole('checkbox',{name:'Tôi đã đọc hồ sơ và xác nhận quyết định này'}));
  await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  expect(await screen.findByText('Đã lưu quyết định vào lịch sử. Khách vẫn tự xác nhận bằng PIN nếu được gỡ giữ.')).toBeInTheDocument();
  expect(server.calls('POST',DECIDE)[0].body).toEqual({commandId:expect.any(String),expectedDecisionId:null,expectedVersion:2,action:'APPROVE',reason:'Đã đối chiếu độc lập với người nhận.'});
  expect(await screen.findByText('Đã đối chiếu độc lập với người nhận.')).toBeInTheDocument();
});
it('keeps an unfinished reason across background refetch and clears confirmation if reason changes',async()=>{
  fakeServer().on('GET',DETAIL,{status:200,body:held()}).install();
  const client=start();const user=userEvent.setup();
  const input=await screen.findByLabelText('Lý do xử lý');
  await user.type(input,'Tôi đang xem xét hồ sơ.');
  await user.click(screen.getByRole('checkbox'));
  await act(async()=>{await client.invalidateQueries({queryKey:['review']});});
  expect(input).toHaveValue('Tôi đang xem xét hồ sơ.');
  await user.type(input,' Thêm thông tin.');
  expect(screen.getByRole('checkbox')).not.toBeChecked();
});
it('handles a conflicting decision without retrying a money-sensitive command',async()=>{
  const server=fakeServer().on('GET',DETAIL,{status:200,body:held()})
    .on('POST',DECIDE,{status:409,body:{code:'REVIEW_DECISION_CONFLICT'}}).install();
  start();const user=userEvent.setup();
  await user.type(await screen.findByLabelText('Lý do xử lý'),'Đã kiểm tra thông tin khách gửi.');
  await user.selectOptions(screen.getByLabelText('Quyết định xử lý'),'CANCEL');
  await user.click(screen.getByRole('checkbox'));
  await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  expect(await screen.findByRole('alert')).toHaveTextContent('Admin khác vừa xử lý lệnh');
  expect(server.calls('POST',DECIDE)).toHaveLength(1);
});
it('offers no actions for final or expired source state even if projection is HELD',async()=>{
  fakeServer().on('GET',DETAIL,{status:200,body:held({current:{...detail().current,status:'EXPIRED'}})}).install();
  start();
  expect(await screen.findByText(/Lệnh đã kết thúc hoặc hết hạn/)).toBeInTheDocument();
  expect(screen.queryByRole('button',{name:'Lưu quyết định'})).not.toBeInTheDocument();
  expect(screen.queryByLabelText('Quyết định xử lý')).not.toBeInTheDocument();
});
it('does not restore a private complaint after logout while a decision response is pending',async()=>{
  let finish!: (reply:{status:number;body:unknown})=>void;
  fakeServer().on('GET',DETAIL,{status:200,body:held()})
    .on('POST',DECIDE,()=>new Promise(resolve=>{finish=resolve;}))
    .on('POST','/v1/auth/web/logout',{status:204}).install();
  const client=start();const user=userEvent.setup();
  await user.type(await screen.findByLabelText('Lý do xử lý'),'Đã kiểm tra và đồng ý xem xét.');
  await user.click(screen.getByRole('checkbox'));await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  await user.click(screen.getByRole('button',{name:'Đăng xuất'}));
  await screen.findByRole('heading',{name:'Đăng nhập'});
  await act(async()=>{finish({status:200,body:record});});
  expect(screen.queryByText(record.reason)).not.toBeInTheDocument();
  await waitFor(()=>expect(client.getQueryCache().getAll()).toHaveLength(0));
});

it('renders legacy history as text and explicitly bounds older history',async()=>{
  fakeServer().on('GET',DETAIL,{status:200,body:held({manualReview:{latest:record,history:[{...record,actorId:null,provenance:'LEGACY'}],hasMore:true}})}).install();
  start(reviewer);
  expect(await screen.findByText(record.reason)).toBeInTheDocument();
  expect(screen.getByText('Tài khoản không còn tồn tại')).toBeInTheDocument();
  expect(screen.getByText(/Hiển thị 20 quyết định mới nhất/)).toBeInTheDocument();
  expect(document.querySelector('.review-note b')).toBeNull();
});
it('keeps the exact command on an explicit retry after an uncertain result and a poll',async()=>{
  let calls=0;let latest:ReviewDecision|null=null;
  const server=fakeServer().on('GET',DETAIL,()=>({status:200,body:held({manualReview:{latest,history:latest?[latest]:[],hasMore:false}})}))
    .on('POST',DECIDE,()=>{calls++;latest=record;return calls===1?{status:503,body:{code:'UNAVAILABLE'}}:{status:200,body:record};}).install();
  const client=start();const user=userEvent.setup();
  await user.type(await screen.findByLabelText('Lý do xử lý'),'Đã kiểm tra độc lập người nhận.');
  await user.click(screen.getByRole('checkbox'));await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  await screen.findByRole('alert');
  expect(server.calls('POST',DECIDE)).toHaveLength(1);
  await act(async()=>{await client.invalidateQueries({queryKey:['review']});});
  await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  await screen.findByText(/Đã lưu quyết định vào lịch sử/);
  expect(server.calls('POST',DECIDE)).toHaveLength(2);
  expect(server.calls('POST',DECIDE)[1].body).toEqual(server.calls('POST',DECIDE)[0].body);
});
it('shows empty queue and keeps HELD locked when clearing filters',async()=>{
  fakeServer().on('GET','/v1/review/transfers?status=HELD',{status:200,body:page([])}).install();
  start(admin,'/held?status=RELEASED');
  await screen.findByText('Không có lệnh khớp bộ lọc');
  await userEvent.click(screen.getByRole('button',{name:'Xoá bộ lọc'}));
  expect(screen.getByLabelText('Trạng thái')).toHaveValue('HELD');
  expect(screen.queryByText('Yêu cầu xem xét')).not.toBeInTheDocument();
});

it('requires confirmation again when another admin decision arrives during a draft',async()=>{
  let latest:ReviewDecision|null=null;
  fakeServer().on('GET',DETAIL,()=>({status:200,body:held({manualReview:{latest,history:latest?[latest]:[],hasMore:false}})})).install();
  const client=start();const user=userEvent.setup();
  const input=await screen.findByLabelText('Lý do xử lý');
  await user.type(input,'Đang kiểm tra trước khi quyết định.');
  await user.click(screen.getByRole('checkbox'));
  latest=record;
  await act(async()=>{await client.invalidateQueries({queryKey:['review']});});
  expect(input).toHaveValue('Đang kiểm tra trước khi quyết định.');
  await waitFor(()=>expect(screen.getByRole('checkbox')).not.toBeChecked());
});
it('limits a Vietnamese reason to500 characters and sends cancellation as a separate command',async()=>{
  const server=fakeServer().on('GET',DETAIL,{status:200,body:held()})
    .on('POST',DECIDE,{status:200,body:{...record,action:'CANCEL',afterStatus:'CANCELLED',approvalExpiresAt:null}}).install();
  start();const user=userEvent.setup();
  await user.selectOptions(await screen.findByLabelText('Quyết định xử lý'),'CANCEL');
  await user.click(screen.getByLabelText('Lý do xử lý'));
  await user.paste('đ'.repeat(501));
  expect(screen.getByLabelText('Lý do xử lý')).toHaveValue('đ'.repeat(500));
  await user.click(screen.getByRole('checkbox'));await user.click(screen.getByRole('button',{name:'Lưu quyết định'}));
  await screen.findByText(/Đã lưu quyết định vào lịch sử/);
  expect(server.calls('POST',DECIDE)[0].body).toMatchObject({action:'CANCEL',reason:'đ'.repeat(500)});
});
