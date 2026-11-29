import { useQuery,useQueryClient } from '@tanstack/react-query';
import { router,useLocalSearchParams,useFocusEffect } from 'expo-router';
import { useCallback,useEffect,useRef,useState } from 'react';
import * as Clipboard from 'expo-clipboard';
import { CircleCheck, CircleX, Clock3, Copy, Hourglass, Repeat, RotateCw, Wallet } from 'lucide-react-native';
import { Alert,AppState,Pressable,StyleSheet,View } from 'react-native';
import type { ReactNode } from 'react';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { sessionEpoch } from '@/session/epoch';
import { messageFor } from '@/api/messages';
import { Screen } from '@/ui/Screen';
import { Text } from '@/ui/Text';
import { Notice } from '@/ui/States';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { PinBoxes } from '@/ui/PinBoxes';
import { Avatar } from '@/ui/Avatar';
import { toast } from '@/ui/Toast';
import { colors } from '@/ui/theme';
import { TextField } from '@/ui/TextField';
import { formatMoney,groupAccount } from '@/ui/format';
import { transferLabels,dateText } from './transferUi';
import { validTransferId } from '@/push/transferLink';
export function TransferDetailScreen(){
 const {id}=useLocalSearchParams<{id?:string}>(),owner=useSession(s=>s.me?.id);
 const queryClient=useQueryClient();
 const [focused,setFocused]=useState(false),[now,setNow]=useState(Date.now());
 const [answer,setAnswer]=useState(''),[pin,setPin]=useState(''),[pinMode,setPinMode]=useState(false);
 const [error,setError]=useState(''),[busy,setBusy]=useState(false);const lock=useRef(false),alive=useRef(true);
 const query=useQuery({queryKey:['transfer',owner,id],queryFn:({signal})=>fd.transfer(id!,signal),
  enabled:!!owner&&validTransferId(id),refetchInterval:q=>focused&&q.state.data?.status==='HELD'?5000:false,refetchIntervalInBackground:false});
 useFocusEffect(useCallback(()=>{
  setFocused(AppState.currentState==='active');const timer=setInterval(()=>setNow(Date.now()),1000);
  const sub=AppState.addEventListener('change',state=>{setFocused(state==='active');setPin('');if(state==='active'&&owner&&validTransferId(id))void query.refetch();});
  // A disabled query (bad id, signed out) must not be fetched by hand either.
  if(owner&&validTransferId(id))void query.refetch();return()=>{clearInterval(timer);sub.remove();setFocused(false);setPin('');};
 },[id,owner]));
 useEffect(()=>{alive.current=true;return()=>{alive.current=false;};},[]);
 const data=query.data,turn=data?.intervention?.turn;
 useEffect(()=>{setAnswer('');},[turn?.seq]);
 useEffect(()=>{setPin('');setPinMode(false);},[data?.status]);
 const expired=!!data?.hold&&now>=Date.parse(data.hold.expiresAt);
 const perform=async(action:'answer'|'release'|'cancel',entered=pin)=>{
  if(lock.current||!data||!owner)return;
  const epoch=sessionEpoch(),secret=entered,version=data.version,seq=turn?.seq,text=answer.trim();
  if(action==='answer'&&(!seq||!text||text.length>500||expired))return;
  if(action==='release'&&(secret.length!==6||!data.intervention?.canRelease||expired))return;
  lock.current=true;setBusy(true);setPin('');setError('');
  try{
   const next=action==='answer'?await fd.answer(data.id,seq!,text):action==='release'
     ?await fd.release(data.id,version,secret):await fd.cancel(data.id,version);
   if(epoch!==sessionEpoch())return;
   queryClient.setQueryData(['transfer',owner,data.id],next);
   if(action==='answer')setAnswer('');
   setPinMode(false);void queryClient.invalidateQueries({queryKey:['history']});void queryClient.invalidateQueries({queryKey:['me']});
  }catch(e){if(epoch===sessionEpoch()&&alive.current){setError(messageFor(e));void query.refetch();}}
  finally{lock.current=false;if(alive.current){setBusy(false);setPin('');}}
 };
 if(!validTransferId(id))return <Screen title="Giao dịch" back><Notice tone="danger" message="Mã giao dịch không hợp lệ."/></Screen>;
 const releasing=!!data&&data.status==='HELD'&&data.direction==='OUT'&&!expired&&pinMode;
 const account=data?.counterparty.accountNumber;
 const actions=!data?undefined:releasing
  ?<Button title="Xác nhận chuyển tiền" loading={busy} disabled={pin.length!==6||!data.intervention?.canRelease} onPress={()=>void perform('release')}/>
  :<View style={styles.footerRow}>
   {data.direction==='OUT'&&data.status!=='HELD'&&account&&<Button title={data.status==='RELEASED'?'Chuyển thêm':'Chuyển lại'} kind="secondary"
    icon={<Repeat size={18} color={colors.ink}/>} style={{flex:1}} onPress={()=>router.replace({pathname:'/transfer/amount',params:{account}})}/>}
   <Button title="Về ví" kind={data.status==='HELD'?'secondary':'primary'} icon={<Wallet size={18} color={data.status==='HELD'?colors.ink:colors.white}/>} style={{flex:1}} disabled={busy} onPress={()=>router.replace('/')}/>
  </View>;
 return <Screen title="Chi tiết giao dịch" back refreshing={query.isFetching} onRefresh={()=>void query.refetch()} footer={actions}>
  {query.isError&&<Notice tone="danger" message={messageFor(query.error)}/>}
  {!data?<Text>Đang tải giao dịch…</Text>:<>
   {/* MoMo-style receipt: status, amount and time first, then labelled rows. */}
   <Card raised={1} style={styles.hero}>
    <StatusIcon status={data.status}/>
    <Text variant="heading" center accessibilityRole="header">{data.direction==='IN'&&data.status==='RELEASED'?'Nhận tiền thành công':transferLabels[data.status]}</Text>
    <Text variant="money" center color={data.status==='RELEASED'?colors.ink:colors.muted}>
     {data.status==='RELEASED'?(data.direction==='IN'?'+':'−'):''}{formatMoney(data.amountMinor)}
    </Text>
    <Text variant="caption" center color={colors.muted}>{dateText(data.createdAt)}</Text>
    {data.status==='RELEASED'&&<Text variant="label" center color={colors.success}>{data.direction==='IN'?'Bạn đã nhận được tiền.':'Giao dịch đã hoàn tất.'}</Text>}
    {(data.status==='CANCELLED'||data.status==='EXPIRED')&&<Text variant="label" center color={colors.muted}>Lệnh đã kết thúc, không thể xác nhận chuyển tiền từ lệnh này.</Text>}
   </Card>
   <Text variant="label" color={colors.muted} style={styles.section}>THÔNG TIN GIAO DỊCH</Text>
   <Card raised={1} style={styles.rows}>
    <Row label={data.direction==='IN'?'Người chuyển':'Người nhận'}>
     <View style={styles.person}>
      <Avatar name={data.counterparty.username??account??'?'} uri={data.counterparty.avatarUrl} size={28}/>
      <Text variant="bodyStrong" numberOfLines={1} style={{flexShrink:1}}>{data.counterparty.username?'@'+data.counterparty.username:'Tài khoản không còn tên'}</Text>
     </View>
    </Row>
    <Row label="Số tài khoản" value={account?groupAccount(account):'Không còn thông tin'}/>
    {data.direction==='OUT'&&<Row label="Nguồn tiền" value="Ví Secure Shark"/>}
    <Row label="Nội dung" value={data.note||'Không có'}/>
    <Row label="Thời gian" value={dateText(data.createdAt)}/>
    <Row label="Mã giao dịch" last>
     <Pressable accessibilityRole="button" accessibilityLabel={'Sao chép mã giao dịch '+data.id} style={styles.copy}
      onPress={()=>void Clipboard.setStringAsync(data.id).then(()=>toast('Đã sao chép mã giao dịch'))}>
      <Text variant="label" numberOfLines={1} ellipsizeMode="middle" style={{flexShrink:1}}>{data.id}</Text>
      <Copy size={16} color={colors.primary}/>
     </Pressable>
    </Row>
   </Card>
   {error&&<Notice tone="danger" message={error} style={{marginTop:16}}/>}
   {data.status==='HELD'&&data.direction==='OUT'&&<>
    <Text variant="label" color={colors.muted} style={styles.section}>XÁC MINH GIAO DỊCH</Text>
    <Card raised={1} style={styles.verify}>
     <Notice message="Tiền chưa bị trừ. Bạn có thể kiểm tra lại với trợ lý hoặc huỷ lệnh này." style={{marginBottom:0}}/>
     {data.hold&&<Row label="Hạn xác minh" value={dateText(data.hold.expiresAt)} last/>}
     {expired?<Notice message="Hạn xác minh đã qua. Hệ thống đang cập nhật trạng thái; lệnh không thể chuyển tiếp." style={{marginBottom:0}}/>:
      pinMode?<>
       <Text color={colors.muted}>Nhập PIN để xác nhận chuyển tiền. Quyền xác nhận có thể hết hạn khi trạng thái thay đổi.</Text>
       <PinBoxes value={pin} onChange={setPin} disabled={busy} error={!!error} label="Nhập mã PIN để xác nhận" onComplete={value=>void perform('release',value)}/>
       <Button title="Quay lại kiểm tra" kind="secondary" disabled={busy} onPress={()=>{setPin('');setPinMode(false);}}/>
      </>:data.intervention?.canRelease?<>
       <Notice message="Lệnh hiện được phép xác nhận lại. Chỉ tiếp tục nếu bạn đã kiểm tra độc lập người nhận." style={{marginBottom:0}}/>
       <Button title="Xác nhận lại bằng PIN" disabled={busy} onPress={()=>setPinMode(true)}/>
      </>:turn?<>
       <Text variant="heading">{data.intervention?.mode==='AI'?'Trợ lý xác minh':'Kiểm tra an toàn'}</Text>
       <Text>{turn.question}</Text>
       <TextField label="Câu trả lời của bạn" multiline value={answer} maxLength={500} editable={!busy} onChangeText={setAnswer}/>
       <Text variant="caption" color={colors.muted} style={{alignSelf:'flex-end',marginTop:-8}}>{answer.trim().length}/500 ký tự</Text>
       <Button title="Gửi câu trả lời" loading={busy} disabled={!answer.trim()} onPress={()=>void perform('answer')}/>
      </>:<Notice message={data.intervention?.releasableAt
       ?'Đã hoàn tất câu hỏi. Hãy đợi đến '+dateText(data.intervention.releasableAt)+' rồi kiểm tra lại trạng thái.'
       :'Chưa đủ điều kiện xác nhận. Bạn có thể huỷ hoặc chờ hệ thống kiểm tra thêm.'} style={{marginBottom:0}}/>}
     {!pinMode&&<View style={styles.footerRow}>
      <Button title="Tải lại" kind="secondary" icon={<RotateCw size={18} color={colors.ink}/>} style={{flex:1}} disabled={busy||query.isFetching} onPress={()=>void query.refetch()}/>
      <Button title="Huỷ lệnh chuyển" kind="danger" style={{flex:1}} disabled={busy} onPress={()=>Alert.alert('Huỷ lệnh chuyển?',
       'Tiền chưa bị trừ nên không phát sinh hoàn tiền.',[{text:'Quay lại',style:'cancel'},{text:'Huỷ lệnh',style:'destructive',onPress:()=>void perform('cancel')}])}/>
     </View>}
    </Card>
   </>}
  </>}
 </Screen>;
}

const STATUS_ICON={
 RELEASED:{Icon:CircleCheck,fg:colors.success,bg:colors.successSoft},
 HELD:{Icon:Clock3,fg:colors.accentInk,bg:colors.accentSoft},
 CANCELLED:{Icon:CircleX,fg:colors.danger,bg:colors.dangerSoft},
 EXPIRED:{Icon:Hourglass,fg:colors.muted,bg:colors.border},
} as const;

function StatusIcon({status}:{status:keyof typeof STATUS_ICON}){
 const {Icon,fg,bg}=STATUS_ICON[status];
 return <View style={[styles.statusIcon,{backgroundColor:bg}]}><Icon size={36} color={fg}/></View>;
}

/** One labelled line of the receipt: label on the left, value (or custom content) on the right. */
function Row({label,value,children,last=false}:{label:string;value?:string;children?:ReactNode;last?:boolean}){
 return <View style={[styles.row,!last&&styles.rowLine]}>
  <Text color={colors.muted} style={styles.rowLabel}>{label}</Text>
  <View style={styles.rowValue}>{children??<Text variant="bodyStrong" style={{textAlign:'right'}}>{value}</Text>}</View>
 </View>;
}

const styles=StyleSheet.create({
 hero:{alignItems:'center',gap:6,paddingVertical:24,marginTop:4},
 statusIcon:{width:64,height:64,borderRadius:32,alignItems:'center',justifyContent:'center',marginBottom:6},
 section:{marginTop:22,marginBottom:8,marginLeft:4,letterSpacing:0.6},
 rows:{paddingVertical:4},
 row:{flexDirection:'row',alignItems:'center',gap:12,minHeight:52,paddingVertical:10},
 rowLine:{borderBottomWidth:StyleSheet.hairlineWidth,borderBottomColor:colors.border},
 rowLabel:{width:110},
 rowValue:{flex:1,alignItems:'flex-end'},
 person:{flexDirection:'row',alignItems:'center',gap:8,maxWidth:'100%'},
 copy:{flexDirection:'row',alignItems:'center',gap:6,minHeight:36,maxWidth:'100%'},
 verify:{gap:14},
 footerRow:{flexDirection:'row',gap:12},
});
