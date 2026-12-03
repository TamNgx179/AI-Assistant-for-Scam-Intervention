import type { ConfigContext, ExpoConfig } from 'expo/config';

/**
 * Secure Shark app config (Android + iOS, dev build).
 * Firebase client files are not committed: point GOOGLE_SERVICES_FILE (Android) and
 * GOOGLE_SERVICE_INFO_PLIST (iOS) at your local copies. See docs/mobile-setup.md.
 */
const androidGoogleServices = process.env.GOOGLE_SERVICES_FILE;
const iosGoogleServices = process.env.GOOGLE_SERVICE_INFO_PLIST;
const apiUrl = process.env.EXPO_PUBLIC_API_URL ?? '';
const appleTeamId = process.env.IOS_APPLE_TEAM_ID;
const apnsEnvironment = process.env.IOS_APNS_ENVIRONMENT ?? 'development';
if (apnsEnvironment !== 'development' && apnsEnvironment !== 'production') {
  throw new Error('IOS_APNS_ENVIRONMENT must be development or production.');
}
// Reversed iOS OAuth client id (public identifier), used when no plist is supplied.
const iosUrlScheme = process.env.GOOGLE_IOS_URL_SCHEME
  ?? 'com.googleusercontent.apps.30459317863-odd5535a9e91uivudvfvfmu69hsaubrv';
// versionName comes from package.json; the build number (Android versionCode) from CI (P23,
// docs/mobile-release.md). A release build must always carry a larger number than the last one.
const { version } = require('./package.json') as { version: string };
const buildNumber = parseBuildNumber(process.env.APP_BUILD_NUMBER);

function parseBuildNumber(raw: string | undefined): number {
  if (raw === undefined || raw === '') return 1;
  const value = Number(raw);
  if (!Number.isInteger(value) || value < 1 || value > 2_100_000_000) {
    throw new Error(`APP_BUILD_NUMBER must be a positive integer, got "${raw}"`);
  }
  return value;
}

export default ({ config }: ConfigContext): ExpoConfig => ({
  ...config,
  name: 'Secure Shark',
  slug: 'fraud-detection',
  scheme: 'frauddetection',
  version,
  orientation: 'portrait',
  icon: './assets/icon.png',
  userInterfaceStyle: 'light',
  backgroundColor: '#F4F7FF',
  ios: {
    bundleIdentifier: 'com.frauddetection.app',
    ...(appleTeamId ? { appleTeamId } : {}),
    supportsTablet: false,
    ...(iosGoogleServices ? { googleServicesFile: iosGoogleServices } : {}),
    infoPlist: {
      NSCameraUsageDescription: 'Secure Shark dùng camera để quét mã QR nhận tiền.',
      UIBackgroundModes: ['remote-notification'],
    },
    entitlements: { 'aps-environment': apnsEnvironment },
  },
  android: {
    package: 'com.frauddetection.app',
    versionCode: buildNumber,
    ...(androidGoogleServices ? { googleServicesFile: androidGoogleServices } : {}),
    adaptiveIcon: {
      // Navy of the brand icon artwork, so the adaptive icon matches the full-bleed iOS icon.
      backgroundColor: '#1B3C54',
      foregroundImage: './assets/android-icon-foreground.png',
      backgroundImage: './assets/android-icon-background.png',
      monochromeImage: './assets/android-icon-monochrome.png',
    },
    permissions: ['android.permission.CAMERA', 'android.permission.POST_NOTIFICATIONS'],
    predictiveBackGestureEnabled: false,
  },
  plugins: [
    'expo-router',
    'expo-font',
    'expo-secure-store',
    ['expo-splash-screen', { backgroundColor: '#1F5EFF', image: './assets/splash-icon.png', imageWidth: 160 }],
    ['expo-media-library', {
      photosPermission: 'Secure Shark cần quyền ảnh để lưu mã QR nhận tiền của bạn.',
      savePhotosPermission: 'Secure Shark lưu mã QR nhận tiền vào thư viện ảnh.',
      isAccessMediaLocationEnabled: false,
      granularPermissions: ['photo'],
    }],
    ['expo-camera', { cameraPermission: 'Secure Shark dùng camera để quét mã QR nhận tiền.', recordAudioAndroid: false }],
    ['expo-notifications', { color: '#1F5EFF' }],
    ['expo-image-picker', {
      photosPermission: 'Secure Shark dùng thư viện ảnh để chọn ảnh đại diện hoặc ảnh mã QR.',
      // Not false: false makes the plugin strip android.permission.CAMERA, which the QR scanner (expo-camera) needs.
      cameraPermission: 'Secure Shark dùng camera để quét mã QR nhận tiền.',
      microphonePermission: false,
    }],
    '@react-native-firebase/app',
    '@react-native-firebase/messaging',
    // Always the explicit scheme: Firebase plists without Google Sign-In enabled have no REVERSED_CLIENT_ID.
    // Firebase files themselves are wired by @react-native-firebase/app from ios/android.googleServicesFile.
    ['react-native-nitro-google-signin', { iosUrlScheme }],
    ['expo-build-properties', {
      // React Native Firebase on iOS needs static frameworks.
      ios: { useFrameworks: 'static', deploymentTarget: '16.4' },
      // Plain HTTP only for a local development API; production uses HTTPS.
      android: { usesCleartextTraffic: apiUrl.startsWith('http://') },
    }],
    './plugins/with-short-cxx-dir',
    './plugins/with-release-signing',
  ],
  // Read at run time by src/features/update (expo-constants), to compare with /app/latest.json.
  extra: { ...config.extra, buildNumber },
  experiments: { typedRoutes: true },
});
