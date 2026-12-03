import type { BehaviourEvent, SessionRisk, TransferSignals } from '@/api/transferTypes';
import type { Endpoints } from '@/api/endpoints';
const unknown:SessionRisk={level:'UNKNOWN',interrupt:false};
type Port=Pick<Endpoints,'openBehaviour'|'signals'>;
/** One bounded queue per visible transfer flow. No field contents, PIN or clipboard text. */
export class BehaviourCollector {
  private events:BehaviourEvent[]=[];private seq=0;private id?:string;private expires=0;
  private pending:{seq:number;events:BehaviourEvent[]}|null=null;
  private opening:Promise<void>|null=null;private sending:Promise<void>|null=null;private active=true;
  private started=Date.now();private background=0;private pasted=false;private attempts=0;private once=new Set<string>();
  risk:SessionRisk=unknown;
  constructor(private port:Port,private changed:(risk:SessionRisk)=>void=()=>{}){this.add('screen_view');}
  add(type:string,values:Record<string,number>={}) {
    if(!this.active)return;
    if(type==='app_background')this.background=Math.min(100,this.background+1);
    if(type==='field_paste')this.pasted=true;
    if(type==='confirm_tap')this.attempts=Math.min(20,this.attempts+1);
    const safe=Object.fromEntries(Object.entries(values).slice(0,5).filter(([k,v])=>/^[a-z_]{1,24}$/.test(k)&&Number.isSafeInteger(v)&&Math.abs(v)<=1e9));
    this.events.push({type,atMs:Math.min(86400000,Math.max(0,Date.now()-this.started)),values:safe});
    if(this.events.length>100)this.events.splice(0,this.events.length-100);
  }
  /** Queues a state event at most once per flow (P28a: the state when a transfer screen opens). */
  addOnce(type:string,values:Record<string,number>={}){if(this.once.has(type))return;this.once.add(type);this.add(type,values);}
  private async open(){
    if(this.id&&Date.now()<this.expires)return;
    this.opening??=this.port.openBehaviour().then(s=>{this.id=s.sessionId;this.expires=Date.parse(s.expiresAt);this.seq=0;this.pending=null;}).finally(()=>{this.opening=null;});
    await this.opening;
  }
  async flush():Promise<void>{
    if(!this.active)return;
    if(this.sending){await this.sending;return;}
    this.sending=(async()=>{
      try{
        await this.open();if(!this.active||!this.id||!this.events.length)return;
        const {events:batch,seq}=this.pending??={events:this.events.slice(0,50),seq:this.seq+1};
        const result=await this.port.signals(this.id,seq,batch);
        if(!this.active)return;
        this.seq=seq;this.events.splice(0,batch.length);this.pending=null;
        this.risk=result?.risk??unknown;this.changed(this.risk);
      }catch(error){if((error as {code?:string})?.code==='SESSION_NOT_FOUND'){this.id=undefined;this.pending=null;}if(this.active){this.risk=unknown;this.changed(unknown);}}
    })().finally(()=>{this.sending=null;});
    await this.sending;
  }
  snapshot():{signals:TransferSignals;sessionId?:string}{
    return {signals:{msFromOpenToConfirm:Math.min(3600000,Math.max(0,Date.now()-this.started)),accountPasted:this.pasted,
      backgroundCount:this.background,confirmAttempts:this.attempts},sessionId:this.id};
  }
  dispose(){this.active=false;this.events=[];}
}
