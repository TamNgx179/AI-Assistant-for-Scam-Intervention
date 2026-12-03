import { create } from 'zustand';
import type { Recipient } from '@/api/types';
import type { TransferIntent, TransferSignals } from '@/api/transferTypes';
import type { PauseAnswer, PauseCheck } from '@/features/safety/pauseCopy';
interface Draft {
  owner:string|null; recipient:Recipient|null; amount:string; note:string; signals:TransferSignals|null; sessionId?:string;
  intent:TransferIntent|null;
  /** P28a: what the platform's precheck said, shown by the "Khoan đã" screen. */
  pause:PauseCheck|null;
  /** P28a: the user went through the pause; sent with the transfer, which is then always held. */
  pauseAnswer:PauseAnswer|null;
  /** P28a: reopen the PIN sheet when the review screen regains focus after the pause. */
  resumePin:boolean;
  /** P28a: after creation, open the verification chat (user's choice on the pause) or the receipt. */
  afterSend:'receipt'|'verify';
  set:(patch:Partial<Omit<Draft,'set'|'clear'>>)=>void;clear:()=>void;
}
const empty={owner:null,recipient:null,amount:'',note:'',signals:null,sessionId:undefined,intent:null,
  pause:null,pauseAnswer:null,resumePin:false,afterSend:'receipt' as const};
export const useTransferDraft=create<Draft>(set=>({...empty,set,clear:()=>set(empty)}));
