import { router,useLocalSearchParams,useFocusEffect } from 'expo-router';
import { useCallback,useEffect,useRef,useState } from 'react';
import { Pressable, StyleSheet, TextInput, View } from 'react-native';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { sessionEpoch } from '@/session/epoch';
import { messageFor } from '@/api/messages';
import type { SessionRisk } from '@/api/transferTypes';
import { Screen } from '@/ui/Screen';
import { Text } from '@/ui/Text';
import { Card } from '@/ui/Card';
import { Button } from '@/ui/Button';
import { Notice } from '@/ui/States';
import { colors, fonts, radius } from '@/ui/theme';
import { useMe } from '@/features/wallet/queries';
import { useTransferDraft } from './draft';
import { BehaviourCollector } from './BehaviourCollector';
import { RecipientSummary } from './transferUi';
import { pendingIntent } from './intent';
import { useTransferBehaviour } from './useTransferBehaviour';
import { useSafetySignals } from '../safety/SafetySignals';
import { clearFlow } from './flow';

const QUICK_AMOUNTS=[100_000,200_000,500_000];
const QUICK_NOTES=['Mình chuyển nhé','Cảm ơn nha','Trả tiền nhé'];
const group=(digits:string)=>digits.replace(/\B(?=(\d{3})+(?!\d))/g,'.');

function Chip({label,onPress,selected=false,disabled=false}:{label:string;onPress:()=>void;selected?:boolean;disabled?:boolean}){
 return <Pressable accessibilityRole="button" accessibilityState={{selected,disabled}} disabled={disabled} onPress={onPress}
  style={[styles.chip,selected&&styles.chipSelected]}>
  <Text variant="label" color={selected?colors.primary:colors.ink}>{label}</Text>
 </Pressable>;
}

export function TransferAmountScreen(){
 const {account,pasted}=useLocalSearchParams<{account?:string;pasted?:string}>();
 const owner=useSession(s=>s.me?.id);const draft=useTransferDraft();const {data:me}=useMe();
 const {call,collector:flow}=useTransferBehaviour(owner);
 // P28a rule 69 (Mức 2): one quiet line while in a call, at most once per app session.
 const safety=useSafetySignals();
 const [hint,setHint]=useState(false);
 useEffect(()=>{if(!hint&&call.state==='active'&&!safety.callHintShown){setHint(true);safety.markCallHint();}},[call.state,hint,safety]);
 const collector=useRef<BehaviourCollector|null>(flow);collector.current=flow;
 const [error,setError]=useState(''),[busy,setBusy]=useState(false);
 const risk=flow?.risk;
 const [recover,setRecover]=useState(false),[recipientReady,setRecipientReady]=useState(false);

 useEffect(()=>{
  let active=true;const epoch=sessionEpoch();setError('');setRecipientReady(false);
  if(!owner||!account||!/^\d{10}$/.test(account)){setError('Chọn người nhận hợp lệ trước khi chuyển tiền.');return;}
  void (async()=>{
   try{
    const unresolved=await pendingIntent(owner);
    if(!active||epoch!==sessionEpoch())return;
    if(unresolved){draft.set({owner,intent:unresolved});setRecover(true);return;}
    const recipient=await fd.lookup(account);
    if(!active||epoch!==sessionEpoch())return;
    if(recipient.self){setError('Không thể chuyển tiền cho chính bạn.');return;}
    if(draft.owner!==owner||draft.recipient?.accountNumber!==recipient.accountNumber)
      draft.set({owner,recipient,amount:'',note:'',intent:null,amountEdits:0,amountShrinking:false,reviewVisits:0,risk:null,precheckId:null,scoreSignals:null});
    setRecipientReady(true);
   }catch(e){if(active&&epoch===sessionEpoch())setError(messageFor(e));}
  })();
  return()=>{active=false;};
 },[account,owner]);
 useEffect(()=>{if(pasted==='1')collector.current?.add('field_paste',{count:1});},[pasted,account]);
 const amount=Number(draft.amount),valid=/^\d+$/.test(draft.amount)&&Number.isSafeInteger(amount)&&amount>=1000&&amount<=50_000_000;
 const next=async()=>{
  if(busy||!valid||!draft.recipient||draft.owner!==owner||draft.recipient.accountNumber!==account||!recipientReady)return;
  if(me&&amount>me.balanceMinor){setError('Số dư không đủ.');return;}
  setBusy(true);setError('');const epoch=sessionEpoch();const value=collector.current;
  value?.add('confirm_tap');await Promise.race([value?.flush(),new Promise(resolve=>setTimeout(resolve,1200))]);
  if(epoch!==sessionEpoch())return;
  draft.set(value?.snapshot()??{signals:{msFromOpenToConfirm:0,accountPasted:false,backgroundCount:0,confirmAttempts:1}});
  // P29: every visit after the first means the user came back from review (backtracks).
  draft.set({reviewVisits:useTransferDraft.getState().reviewVisits+1});
  setBusy(false);router.push('/transfer/review');
 };
 if(recover)return <Screen title="Lệnh chưa rõ kết quả" back><Notice message="Bạn có một lệnh cần kiểm tra kết quả trước khi tạo lệnh mới."/>
  <Button title="Kiểm tra lệnh trước" onPress={()=>router.replace('/transfer/review')}/></Screen>;
 const ready=!!draft.recipient&&draft.owner===owner&&draft.recipient.accountNumber===account&&recipientReady;
 // P29: a correction starts when the amount gets shorter after it was growing (amountEdits).
 const setAmount=(digits:string)=>{
  const value=digits.replace(/\D/g,'').replace(/^0+/,'').slice(0,8);const state=useTransferDraft.getState();
  const shrinking=value.length<state.amount.length;
  draft.set({amount:value,amountShrinking:shrinking,amountEdits:Math.min(100,state.amountEdits+(shrinking&&!state.amountShrinking?1:0))});
  collector.current?.add('amount_edit',{count:1});
 };
 return <Screen title="Chuyển tiền tới" back footer={<Button title="Tiếp tục" loading={busy} disabled={!valid||!ready} onPress={()=>void next()}/>}>
  {error&&<Notice tone="danger" message={error}/>}
  {hint&&<Notice message="Bạn đang trong cuộc gọi. Nếu ai đó đang hướng dẫn bạn chuyển tiền, hãy dừng lại."/>}
  {ready&&draft.recipient&&<RecipientSummary recipient={draft.recipient}/>}
  <Card raised={1} style={styles.amountCard}>
   <View style={styles.amountRow}>
    <TextInput accessibilityLabel="Số tiền (đ)" editable={recipientReady} keyboardType="number-pad" inputMode="numeric"
     value={group(draft.amount)} placeholder="0" placeholderTextColor={colors.subtle} maxLength={10}
     onChangeText={setAmount} style={styles.amountInput}/>
    <Text style={styles.currency}>đ</Text>
   </View>
   <View style={styles.underline}/>
   <Text variant="caption" center color={draft.amount&&!valid?colors.danger:colors.muted}>Từ 1.000 đến 50.000.000 đ mỗi lần</Text>
   <View style={styles.chips}>
    {QUICK_AMOUNTS.map(value=><Chip key={value} label={group(String(value))} disabled={!recipientReady} onPress={()=>setAmount(String(value))}/>)}
   </View>
   <TextInput accessibilityLabel="Nội dung chuyển khoản" editable={recipientReady} value={draft.note} maxLength={140}
    placeholder="Thêm lời nhắn" placeholderTextColor={colors.subtle} onChangeText={note=>draft.set({note})} style={styles.note}/>
   <View style={styles.chips}>
    {QUICK_NOTES.map(note=><Chip key={note} label={note} selected={draft.note===note} disabled={!recipientReady} onPress={()=>draft.set({note})}/>)}
   </View>
  </Card>
  {risk?.interrupt&&<Notice message={risk.firstQuestion||'Có dấu hiệu cần kiểm tra thêm. Hãy xác minh người nhận qua kênh độc lập.'}/>}
 </Screen>;
}

const styles=StyleSheet.create({
 amountCard:{alignItems:'stretch',gap:12,paddingVertical:20,marginBottom:12},
 amountRow:{flexDirection:'row',alignItems:'flex-end',justifyContent:'center',gap:4},
 amountInput:{fontFamily:fonts.bold,fontSize:36,lineHeight:44,color:colors.ink,minWidth:60,textAlign:'center',padding:0},
 currency:{fontFamily:fonts.bold,fontSize:28,lineHeight:40,color:colors.ink,textDecorationLine:'underline'},
 underline:{alignSelf:'center',width:140,height:2,borderRadius:1,backgroundColor:colors.primary},
 chips:{flexDirection:'row',flexWrap:'wrap',justifyContent:'center',gap:8},
 chip:{minHeight:36,paddingHorizontal:14,justifyContent:'center',borderRadius:radius.pill,borderWidth:1,borderColor:colors.border,backgroundColor:colors.surface},
 chipSelected:{borderColor:colors.primary,backgroundColor:colors.primarySoft},
 note:{fontFamily:fonts.regular,fontSize:16,color:colors.ink,textAlign:'center',paddingVertical:10,
  borderBottomWidth:1,borderStyle:'dashed',borderColor:colors.border,marginTop:4},
});
