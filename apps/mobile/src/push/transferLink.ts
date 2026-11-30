const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
export const validTransferId=(value:unknown):value is string=>typeof value==='string'&&UUID.test(value);
export function transferIdFrom(data:unknown):string|null{
 if(!data||typeof data!=='object')return null;
 const id=(data as Record<string,unknown>).transferId;
 return validTransferId(id)?id:null;
}

/** P18: the conversation a chat notice is about (UUID only). */
export function conversationIdFrom(data:unknown):string|null{
 if(!data||typeof data!=='object')return null;
 const id=(data as Record<string,unknown>).conversationId;
 return validTransferId(id)?id:null;
}

/** Where a tapped notice leads: a transfer receipt or a chat thread; null when the data has neither. */
export function pushTarget(data:unknown):{kind:'transfer'|'chat';id:string}|null{
 const transfer=transferIdFrom(data);
 if(transfer)return {kind:'transfer',id:transfer};
 const chat=conversationIdFrom(data);
 return chat?{kind:'chat',id:chat}:null;
}
