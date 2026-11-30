import { useFocusEffect } from 'expo-router';
import { useCallback,useState } from 'react';
import { AppState } from 'react-native';
import { fd } from '@/session/session';
import { flowFor } from './flow';
import { useCallObservation } from '../behaviour/useCallObservation';
export function useTransferBehaviour(owner?:string){
 const [,changed]=useState(0);
 const call=useCallObservation(state=>{if(owner&&state==='active')flowFor(owner,fd).add('call_active',{active:1});});
 useFocusEffect(useCallback(()=>{
  if(!owner)return;
  const collector=flowFor(owner,fd);
  const tick=async()=>{if(AppState.currentState==='active'){await collector.flush();changed(v=>v+1);}};
  const timer=setInterval(()=>void tick(),3000);
  const sub=AppState.addEventListener('change',state=>collector.add(state==='active'?'app_foreground':'app_background'));
  return()=>{clearInterval(timer);sub.remove();};
 },[owner]));
 return {call,collector:owner?flowFor(owner,fd):null};
}

