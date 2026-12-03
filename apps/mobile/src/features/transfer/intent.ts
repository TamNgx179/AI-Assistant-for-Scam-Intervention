import * as SecureStore from 'expo-secure-store';
import * as Crypto from 'expo-crypto';
import { ApiError } from '@/api/errors';
import type { TransferIntent } from '@/api/transferTypes';

const options={keychainAccessible:SecureStore.AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY};
const key=(owner:string)=>'fd.pending.'+owner;
export function newIntent(input: Omit<TransferIntent,'key'|'createdAt'>):TransferIntent {
  return {...input,key:Crypto.randomUUID(),createdAt:Date.now()};
}
export async function saveIntent(intent:TransferIntent) {
  const value=JSON.stringify(intent);
  // Bounded even for multi-byte Vietnamese notes. Never includes authentication secrets.
  if(encodeURIComponent(value).replace(/%[A-F\d]{2}/gi,'x').length>1900)throw new ApiError(0,'RECOVERY_UNAVAILABLE');
  try{await SecureStore.setItemAsync(key(intent.owner),value,options);}
  catch{throw new ApiError(0,'RECOVERY_UNAVAILABLE');}
}
export async function pendingIntent(owner:string):Promise<TransferIntent|null>{
  const value=await SecureStore.getItemAsync(key(owner),options);
  if(!value)return null;
  try{
    const item=JSON.parse(value) as TransferIntent;
    if(item.owner!==owner||!/^[a-f0-9-]{36}$/i.test(item.key)||typeof item.recipient!=='string'
      ||!Number.isSafeInteger(item.amountMinor)||typeof item.note!=='string'||item.note.length>140
      ||!item.signals||!Number.isFinite(item.createdAt))throw new Error();
    const s=item.signals;
    if(!Number.isInteger(s.msFromOpenToConfirm)||s.msFromOpenToConfirm<0||s.msFromOpenToConfirm>3600000
      ||typeof s.accountPasted!=='boolean'||!Number.isInteger(s.backgroundCount)||s.backgroundCount<0||s.backgroundCount>100
      ||!Number.isInteger(s.confirmAttempts)||s.confirmAttempts<0||s.confirmAttempts>20)throw new Error();
    const optionalFlag=(v:unknown)=>v===undefined||v===null||typeof v==='boolean';
    if(!optionalFlag(s.callActive)||!optionalFlag(s.screenCaptured)
      ||(item.pauseAnswer!==undefined&&!['YES','NO','SKIPPED'].includes(item.pauseAnswer)))throw new Error();
    // P29 fields of a newer app: optional, but well formed when present.
    if(!optionalFlag(s.screenSharedEarlier)||!optionalFlag(s.sensitiveInCall)
      ||(item.precheckId!==undefined&&!/^[a-f0-9-]{36}$/i.test(item.precheckId)))throw new Error();
    return item;
  }catch{throw new ApiError(0,'RECOVERY_UNAVAILABLE');}
}
export const clearIntent=(owner:string)=>SecureStore.deleteItemAsync(key(owner),options);
