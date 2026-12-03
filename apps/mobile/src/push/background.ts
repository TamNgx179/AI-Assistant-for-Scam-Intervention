import { Platform } from 'react-native';

import { firebaseMessaging } from './firebase';
import { presentPush } from './present';

// Android pushes are data-only, so the app draws them itself, also when it was closed (FCM starts a
// headless task for this handler). iOS shows the APNs alert on its own while in the background.
// Expo Go has no Firebase: nothing is registered there.
const firebase = firebaseMessaging();
firebase?.setBackgroundMessageHandler(firebase.getMessaging(), async (message) => {
  if (Platform.OS === 'android') await presentPush(message).catch(() => undefined);
});
