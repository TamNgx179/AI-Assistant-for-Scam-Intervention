import { getMessaging, setBackgroundMessageHandler } from '@react-native-firebase/messaging';

// Pushes with a `notification` part are drawn by the OS while the app is in the background or
// closed. The handler must exist (and return a promise) but has nothing to do yet.
setBackgroundMessageHandler(getMessaging(), async () => undefined);
