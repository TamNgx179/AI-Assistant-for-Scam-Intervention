const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
export const validTransferId=(value:unknown):value is string=>typeof value==='string'&&UUID.test(value);
export function transferIdFrom(data:unknown):string|null{
 if(!data||typeof data!=='object')return null;
 const id=(data as Record<string,unknown>).transferId;
 return validTransferId(id)?id:null;
}
