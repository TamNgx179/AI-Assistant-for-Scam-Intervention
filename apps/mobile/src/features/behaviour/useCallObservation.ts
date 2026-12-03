import { requireOptionalNativeModule, type EventSubscription } from 'expo-modules-core';
import { useFocusEffect } from 'expo-router';
import { useCallback,useRef,useState } from 'react';
import { simulateCall } from '@/runtime';
import { Alert, AppState, PermissionsAndroid,Platform } from 'react-native';
export type CallState='active'|'inactive'|'unknown';
interface Snapshot { state:CallState;source:string }
interface Bridge {
 start():Promise<Snapshot>;
 snapshot():Promise<Snapshot>;
 stop():Promise<void>;
 addListener?(event:'onCallStateChanged',listener:(snapshot:Snapshot)=>void):EventSubscription;
}
// Expo Go has no CallKit module; EXPO_PUBLIC_SIMULATE_CALL=true there reports an active call (a test aid, not a real signal).
const simulated:Bridge|null=simulateCall?{start:async()=>({state:'active',source:'simulated'}),snapshot:async()=>({state:'active',source:'simulated'}),stop:async()=>undefined}:null;
const native=requireOptionalNativeModule<Bridge>('SecureSharkCallObserver')??simulated;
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
 const read=useRef<(start?:boolean)=>Promise<void>>(async()=>undefined);
 useFocusEffect(useCallback(()=>{
  let disposed=false,foreground=AppState.currentState==='active',revision=0;
  let last:CallState='unknown';
  const publish=(next:CallState)=>{
   setState(next);
   if(next!==last){last=next;callback.current(next);}
  };
  const refresh=async(start=false)=>{
   if(disposed||!foreground)return;
   const request=++revision;
   let next:CallState='unknown';
   try{
    const result=await (start?native?.start():native?.snapshot());
    if(result?.state==='active'||result?.state==='inactive')next=result.state;
   }catch{/* A missing or failed native signal remains unknown. */}
   // A result from before background/blur, or before a newer CallKit event, is obsolete.
   if(!disposed&&foreground&&request===revision)publish(next);
  };
  read.current=refresh;
  let calls:EventSubscription|undefined;
  if(Platform.OS==='ios'){
   try{
    calls=native?.addListener?.('onCallStateChanged',snapshot=>{
     if(disposed||!foreground)return;
     ++revision;
     publish(snapshot.state==='active'||snapshot.state==='inactive'?snapshot.state:'unknown');
    });
   }catch{/* Older native builds can still use snapshots until rebuilt. */}
  }
  setState('unknown');
  void refresh(true);
  const interval=setInterval(()=>void refresh(),2000);
  const sub=AppState.addEventListener('change',value=>{
   const next=value==='active';
   if(next===foreground)return;
   foreground=next;
   ++revision;
   if(foreground)void refresh(true);
   else{publish('unknown');void native?.stop().catch(()=>undefined);}
  });
  return()=>{
   disposed=true;++revision;
   clearInterval(interval);sub.remove();calls?.remove();
   if(read.current===refresh)read.current=async()=>undefined;
   void native?.stop().catch(()=>undefined);
  };
 },[]));
 const request=async()=>{
  const result=await requestCallPermission();
  if(result==='denied'){setState('unknown');return;}
  if(result==='granted')await read.current(true);
 };
 return {state,request,available:!!native};
}
