import type { Endpoints } from '@/api/endpoints';
import { sessionEpoch } from '@/session/epoch';
import { BehaviourCollector } from './BehaviourCollector';
let current:{owner:string;epoch:number;collector:BehaviourCollector}|null=null;
export function flowFor(owner:string,port:Endpoints){
 if(current?.owner!==owner||current.epoch!==sessionEpoch()){
  clearFlow();current={owner,epoch:sessionEpoch(),collector:new BehaviourCollector(port)};
 }
 return current.collector;
}
export function currentFlow(owner:string){
 return current?.owner===owner&&current.epoch===sessionEpoch()?current.collector:null;
}
export function clearFlow(){current?.collector.dispose();current=null;}

