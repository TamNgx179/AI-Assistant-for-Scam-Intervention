import { requireOptionalNativeModule } from 'expo-modules-core';
import { useFocusEffect } from 'expo-router';
import { useCallback,useRef,useState } from 'react';
import { Alert, AppState, PermissionsAndroid,Platform } from 'react-native';
export type CallState='active'|'inactive'|'unknown';
interface Snapshot { state:CallState;source:string }
interface Bridge {start():Promise<Snapshot>;snapshot():Promise<Snapshot>;stop():Promise<void>}
const native=requireOptionalNativeModule<Bridge>('SecureSharkCallObserver');
export type CallPermission='granted'|'denied'|'declined'|'unavailable';

/** True when this build has the native call observer (Android / iOS dev or release build). */
export const callObservationAvailable=()=>!!native;
/** P28a: the session-wide observer (features/safety) polls the same native module. */
export const callObserver=():Bridge|null=>native;

/**
 * Asks for call-state access after explaining it (Android READ_PHONE_STATE). Used from Profile, so the
 * transfer screens stay free of setup buttons. iOS needs no permission for CallKit call state.
 */
export async function requestCallPermission():Promise<CallPermission>{
 if(!native)return 'unavailable';
 if(Platform.OS!=='android')return 'granted';
 const accepted=await new Promise<boolean>(resolve=>Alert.alert('Nhận biết trạng thái cuộc gọi',
  'Chỉ kiểm tra có cuộc gọi đang diễn ra để hỗ trợ cảnh báo khi chuyển tiền. Không thu âm, không đọc số điện thoại.',
  [{text:'Để sau',style:'cancel',onPress:()=>resolve(false)},{text:'Tiếp tục',onPress:()=>resolve(true)}],{cancelable:true,onDismiss:()=>resolve(false)}));
 if(!accepted)return 'declined';
 const granted=await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.READ_PHONE_STATE);
 return granted===PermissionsAndroid.RESULTS.GRANTED?'granted':'denied';
}

export function useCallObservation(onState:(value:CallState)=>void) {
 const [state,setState]=useState<CallState>('unknown');
 const callback=useRef(onState);callback.current=onState;
 const focused=useRef(false),last=useRef<CallState>('unknown');
 const read=useCallback(async(start=false)=>{
  if(!focused.current)return;
  try{
   const result=await (start?native?.start():native?.snapshot());
   if(!focused.current)return;
   const next=result?.state??'unknown';setState(next);
   if(next!==last.current){last.current=next;callback.current(next);}
  }catch{if(focused.current)setState('unknown');}
 },[]);
 useFocusEffect(useCallback(()=>{
  focused.current=true;last.current='unknown';void read(true);
  const interval=setInterval(()=>{if(AppState.currentState==='active')void read();},2000);
  const sub=AppState.addEventListener('change',value=>{
   if(value==='active')void read(true);
   else{setState('unknown');last.current='unknown';void native?.stop().catch(()=>undefined);}
  });
  return()=>{focused.current=false;clearInterval(interval);sub.remove();void native?.stop().catch(()=>undefined);};
 },[read]));
 const request=async()=>{
  const result=await requestCallPermission();
  if(result==='denied'){setState('unknown');return;}
  if(result==='granted')await read(true);
 };
 return {state,request,available:!!native};
}
