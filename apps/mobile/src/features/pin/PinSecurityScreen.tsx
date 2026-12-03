import { AppState } from 'react-native';
import { router, useLocalSearchParams } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { messageFor } from '@/api/messages';
import { ApiError } from '@/api/errors';
import { PinBoxes } from '@/ui/PinBoxes';
import { Button } from '@/ui/Button';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { TextField } from '@/ui/TextField';
import { Text } from '@/ui/Text';
import { useSecureWindow } from '@/features/safety/SafetySignals';

export function PinSecurityScreen() {
  useSecureWindow(); // P28a rule 68: FLAG_SECURE where sharing cannot be detected
  const reset=useLocalSearchParams<{mode?:string}>().mode==='reset';
  const me=useSession(s=>s.me);
  const [step,setStep]=useState(reset?1:0),[pin,setPin]=useState(''),[password,setPassword]=useState(''),[otp,setOtp]=useState('');
  const current=useRef(''),first=useRef(''),locked=useRef(false);
  const [busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
  const [until,setUntil]=useState(0);
  useEffect(()=>{const sub=AppState.addEventListener('change',state=>{if(state!=='active'){
    current.current='';first.current='';setPin('');setPassword('');setOtp('');setStep(reset?1:0);
  }});return()=>{sub.remove();current.current='';first.current='';};},[reset]);
  const requestOtp=async()=>{
    if(locked.current||Date.now()<until)return;
    locked.current=true;setBusy(true);setError('');
    try{await fd.pinResetOtp();setUntil(Date.now()+60_000);setNotice('Đã gửi mã OTP đến email của bạn.');}
    catch(e){setError(messageFor(e));if(e instanceof ApiError&&e.retryAfterSeconds)setUntil(Date.now()+e.retryAfterSeconds*1000);}
    finally{locked.current=false;setBusy(false);}
  };
  const submit=async(pin:string)=>{
    if(locked.current||pin.length!==6)return;
    setError('');
    if(step===0){current.current=pin;setPin('');setStep(1);return;}
    if(step===1){first.current=pin;setPin('');setStep(2);return;}
    if(pin!==first.current){first.current='';setPin('');setStep(1);setError('Hai mã PIN mới không khớp.');return;}
    if(reset && (me?.hasPassword?!password:!/^\d{6}$/.test(otp))){setError(me?.hasPassword?'Nhập mật khẩu tài khoản.':'Nhập mã OTP email gồm 6 số.');return;}
    locked.current=true;setBusy(true);
    const next=pin,old=current.current,proof=password,code=otp;
    setPin('');current.current='';first.current='';setPassword('');setOtp('');
    try{
      if(reset)await fd.resetPin({newPin:next,...(me?.hasPassword?{password:proof}:{otp:code})});
      else await fd.changePin({currentPin:old,newPin:next});
      router.back();
    }catch(e){setError(messageFor(e));setStep(reset?1:0);}
    finally{locked.current=false;setBusy(false);}
  };
  return <Screen title={reset?'Đặt lại mã PIN':'Đổi mã PIN'} back footer={
    <Button title={step===2?'Lưu mã PIN':'Tiếp tục'} loading={busy} disabled={pin.length!==6} onPress={()=>void submit(pin)}/>}>
    <Text style={{marginBottom:16}}>{reset?'Xác minh tài khoản rồi chọn mã PIN mới.':'Nhập PIN hiện tại, sau đó tạo mã mới và nhập lại để xác nhận.'}</Text>
    {error&&<Notice tone="danger" message={error}/>}
    {notice&&<Notice tone="info" message={notice}/>}
    {reset&&(me?.hasPassword?<TextField label="Mật khẩu tài khoản" password value={password} onChangeText={setPassword} editable={!busy}/>
      :<><Button title="Gửi mã OTP qua email" kind="secondary" loading={busy} onPress={()=>void requestOtp()}/>
        <TextField label="Mã OTP email" keyboardType="number-pad" maxLength={6} value={otp} onChangeText={setOtp} editable={!busy}/></>)}
    <PinBoxes value={pin} onChange={setPin} onComplete={value=>void submit(value)} disabled={busy} error={!!error} autoFocus={!reset}
      label={step===0?'Mã PIN hiện tại':step===1?'Mã PIN mới':'Nhập lại mã PIN mới'}/>
  </Screen>;
}
