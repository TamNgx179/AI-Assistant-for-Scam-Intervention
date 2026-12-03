import * as Notifications from 'expo-notifications';
import { router } from 'expo-router';
import { useEffect,useRef } from 'react';
import { useSession } from '@/session/store';
import { firebaseMessaging } from './firebase';
import { pushTarget } from './transferLink';

/** Notifications are hints only: the destination always fetches the owner-authorized transfer or chat. */
/** Lets the protected (app) group mount before a tap navigates into it. */
const NAVIGATION_DELAY_MS=300;

export function TransferNotifications(){
 const status=useSession(s=>s.status),owner=useSession(s=>s.me?.id);
 const pending=useRef<{id:string;kind:'transfer'|'chat';owner?:string}|null>(null),seen=useRef(new Set<string>()),lastOwner=useRef(owner);
 const navigation=useRef({status,owner});navigation.current={status,owner};
 const timer=useRef<ReturnType<typeof setTimeout>|null>(null);
 const deliver=()=>{
  const next=pending.current,session=navigation.current;
  if(!next||session.status!=='signedIn'||!session.owner)return;
  if(next.owner&&next.owner!==session.owner){pending.current=null;return;}
  // On a cold start the tap arrives while the app is still signing in. Stack.Protected only mounts
  // the (app) group after the 'signedIn' render, so navigate on the next tick, then re-check that
  // the same account is still signed in.
  if(timer.current)clearTimeout(timer.current);
  timer.current=setTimeout(()=>{
   timer.current=null;
   const now=navigation.current;
   if(pending.current!==next||now.status!=='signedIn'||now.owner!==session.owner)return;
   pending.current=null;
   if(next.kind==='chat')router.push({pathname:'/chat/[id]',params:{id:next.id}});
   else router.push({pathname:'/transfers/[id]',params:{id:next.id}});
  },NAVIGATION_DELAY_MS);
 };
 useEffect(()=>{
  const accept=(data:unknown,key?:string)=>{
   const target=pushTarget(data);if(!target)return;const id=target.id;
   const dedupe=key??id;if(seen.current.has(dedupe))return;
   seen.current.add(dedupe);if(seen.current.size>100)seen.current.delete(seen.current.values().next().value!);
   pending.current={id,kind:target.kind,owner:navigation.current.owner};deliver();
  };
  const foreground=Notifications.addNotificationResponseReceivedListener(response=>{
   accept(response.notification.request.content.data,response.notification.request.identifier);
  });
  const firebase=firebaseMessaging();
  const opened=firebase?firebase.onNotificationOpenedApp(firebase.getMessaging(),message=>accept(message.data,message.messageId)):()=>undefined;
  if(firebase)void firebase.getInitialNotification(firebase.getMessaging()).then(message=>{if(message)accept(message.data,message.messageId);}).catch(()=>undefined);
  void Notifications.getLastNotificationResponseAsync().then(response=>{
   if(response)accept(response.notification.request.content.data,response.notification.request.identifier);
  }).catch(()=>undefined);
  return()=>{foreground.remove();opened();if(timer.current)clearTimeout(timer.current);};
 },[]);
 useEffect(()=>{
  if(lastOwner.current&&owner!==lastOwner.current){pending.current=null;seen.current.clear();}
  lastOwner.current=owner;deliver();
 },[status,owner]);
 return null;
}
