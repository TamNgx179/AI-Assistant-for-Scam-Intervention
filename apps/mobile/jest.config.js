/** Jest + React Native Testing Library on the jest-expo preset. Native modules are mocked in jest.setup.ts. */
module.exports = {
  preset: 'jest-expo',
  testTimeout: 15000,
  setupFiles: ['<rootDir>/jest.setup.ts'],
  // Reanimated 4.7+ / Worklets: load their web-only initializers under Jest (the native ones need JSI).
  resolver: 'react-native-reanimated/jest/resolver',
  testMatch: ['<rootDir>/src/**/__tests__/**/*.test.ts?(x)'],
  moduleNameMapper: {
    '^@/(.*)$': '<rootDir>/src/$1',
    // The react-native export condition points at an .mjs file Jest cannot load; use the CJS build.
    '^lucide-react-native$': '<rootDir>/node_modules/lucide-react-native/dist/cjs/lucide-react-native.js',
  },
  transformIgnorePatterns: [
    'node_modules/(?!((jest-)?react-native|react-native-.*|@react-native(-community)?/.*|@react-native-firebase/.*|expo(nent)?|expo-.*|@expo(nent)?/.*|@expo-google-fonts/.*|react-native-svg|react-native-qrcode-svg|lucide-react-native|react-native-nitro-.*|test-renderer)/)',
  ],
};
