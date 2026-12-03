import { useFocusEffect } from 'expo-router';
import { useCallback,useRef,useState } from 'react';
import { AppState } from 'react-native';
import { fd } from '@/session/session';
import { flowFor } from './flow';
import { useSafetySignals } from '../safety/SafetySignals';
/**
 * The transfer flow's behaviour queue. P28a: the call and screen capture states come from the
 * session-wide SafetySignalsProvider; the state at the moment a transfer screen opens is queued once
 * per flow, later changes are queued by the provider.
 */
export function useTransferBehaviour(owner?:string){
 const [,changed]=useState(0);
 const safety=useSafetySignals();
 // Read at focus time, not the state of the first render.
 const now=useRef(safety);now.current=safety;
 useFocusEffect(useCallback(()=>{
  if(!owner)return;
  const collector=flowFor(owner,fd);
  if(now.current.call==='active')collector.addOnce('call_active',{active:1});
  if(now.current.capture==='on')collector.addOnce('screen_captured_on');
  const tick=async()=>{if(AppState.currentState==='active'){await collector.flush();changed(v=>v+1);}};
  const timer=setInterval(()=>void tick(),3000);
  const sub=AppState.addEventListener('change',state=>collector.add(state==='active'?'app_foreground':'app_background'));
  return()=>{clearInterval(timer);sub.remove();};
 },[owner]));
 return {call:{state:safety.call},collector:owner?flowFor(owner,fd):null};
}
