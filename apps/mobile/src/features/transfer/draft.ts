import { create } from 'zustand';
import type { Recipient } from '@/api/types';
import type { TransferIntent, TransferSignals } from '@/api/transferTypes';
interface Draft {
  owner:string|null; recipient:Recipient|null; amount:string; note:string; signals:TransferSignals|null; sessionId?:string;
  intent:TransferIntent|null;
  set:(patch:Partial<Omit<Draft,'set'|'clear'>>)=>void;clear:()=>void;
}
const empty={owner:null,recipient:null,amount:'',note:'',signals:null,sessionId:undefined,intent:null};
export const useTransferDraft=create<Draft>(set=>({...empty,set,clear:()=>set(empty)}));
