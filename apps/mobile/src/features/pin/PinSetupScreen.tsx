import { AppState } from 'react-native';
import { useEffect, useRef, useState } from 'react';
import { fd, loadMe, signOut } from '@/session/session';
import { messageFor } from '@/api/messages';
import { ApiError } from '@/api/errors';
import { Screen } from '@/ui/Screen';
import { Text } from '@/ui/Text';
import { PinBoxes } from '@/ui/PinBoxes';
import { Button } from '@/ui/Button';
import { Notice } from '@/ui/States';
import { useSecureWindow } from '@/features/safety/SafetySignals';

export function PinSetupScreen() {
  useSecureWindow(); // P28a rule 68: FLAG_SECURE where sharing cannot be detected
  const [pin,setPin]=useState(''); const first=useRef('');
  const [repeat,setRepeat]=useState(false); const [busy,setBusy]=useState(false); const lock=useRef(false);
  const [error,setError]=useState('');
  useEffect(()=>{const sub=AppState.addEventListener('change',state=>{if(state!=='active'){first.current='';setPin('');setRepeat(false);}});
    return()=>{sub.remove();first.current='';};},[]);
  const submit=async(pin:string)=>{
    if(lock.current || pin.length!==6) return;
    if(!repeat) { first.current=pin;setPin('');setRepeat(true);setError('');return; }
    if(first.current!==pin) { setError('Hai mã PIN không khớp. Nhập lại từ đầu.');first.current='';setPin('');setRepeat(false);return; }
    lock.current=true;setBusy(true);setError('');
    const secret=pin;setPin('');first.current='';
    try { await fd.createPin(secret);await loadMe(); }
    catch(e) {
      if(e instanceof ApiError && e.code==='PIN_ALREADY_SET') { try {await loadMe();}catch(cause){setError(messageFor(cause));} }
      else setError(messageFor(e));
      setRepeat(false);
    } finally {lock.current=false;setBusy(false);}
  };
  // Primary action sits in the fixed footer so it stays visible under the keypad on short screens.
  return <Screen title={repeat?'Nhập lại mã PIN':'Tạo mã PIN'} footer={
    <Button title={repeat?'Tạo mã PIN':'Tiếp tục'} loading={busy} disabled={pin.length!==6} onPress={()=>void submit(pin)}/>}>
    <Text center style={{marginBottom:24}}>Mã PIN 6 số dùng để xác nhận chuyển tiền. Chọn mã khó đoán và giữ bí mật.</Text>
    {error&&<Notice tone="danger" message={error}/>}
    <PinBoxes value={pin} onChange={setPin} onComplete={value=>void submit(value)} disabled={busy} error={!!error} label={repeat?'Nhập lại mã PIN':'Mã PIN mới'}/>
    {repeat&&<Button style={{marginTop:16}} title="Nhập lại từ đầu" kind="secondary" disabled={busy} onPress={()=>{first.current='';setPin('');setRepeat(false);}}/>}
    <Button style={{marginTop:12}} title="Đăng xuất" kind="secondary" disabled={busy} onPress={()=>void signOut()}/>
  </Screen>;
}
