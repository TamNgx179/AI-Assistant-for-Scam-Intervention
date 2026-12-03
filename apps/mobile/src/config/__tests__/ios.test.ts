import type { ExpoConfig } from 'expo/config';

const saved = {
  team: process.env.IOS_APPLE_TEAM_ID,
  apns: process.env.IOS_APNS_ENVIRONMENT,
};

function resolve(): ExpoConfig {
  let result!: ExpoConfig;
  jest.isolateModules(() => {
    result = require('../../../app.config').default({ config: {} });
  });
  return result;
}

beforeEach(() => {
  delete process.env.IOS_APPLE_TEAM_ID;
  delete process.env.IOS_APNS_ENVIRONMENT;
});

afterEach(() => {
  for (const [name, value] of Object.entries({ IOS_APPLE_TEAM_ID: saved.team, IOS_APNS_ENVIRONMENT: saved.apns })) {
    if (value === undefined) delete process.env[name];
    else process.env[name] = value;
  }
});

describe('iOS build configuration', () => {
  // AC-6: native settings survive clean Expo prebuilds.
  it('defaults to development APNs and keeps the registered bundle and native requirements', () => {
    const config = resolve();
    expect(config.ios).toMatchObject({
      bundleIdentifier: 'com.frauddetection.app',
      entitlements: { 'aps-environment': 'development' },
      infoPlist: { UIBackgroundModes: ['remote-notification'] },
    });
    expect(config.ios?.appleTeamId).toBeUndefined();
    expect(config.plugins).toContainEqual(['expo-build-properties', expect.objectContaining({
      ios: { useFrameworks: 'static', deploymentTarget: '16.4' },
    })]);
  });

  it('supports a distribution APNs environment and a signing team without changing the bundle', () => {
    process.env.IOS_APNS_ENVIRONMENT = 'production';
    process.env.IOS_APPLE_TEAM_ID = 'ABCDE12345';
    expect(resolve().ios).toMatchObject({
      bundleIdentifier: 'com.frauddetection.app',
      appleTeamId: 'ABCDE12345',
      entitlements: { 'aps-environment': 'production' },
    });
  });

  it('rejects an invalid APNs environment before generating the native project', () => {
    process.env.IOS_APNS_ENVIRONMENT = 'release';
    expect(resolve).toThrow('IOS_APNS_ENVIRONMENT must be development or production.');
  });
});
