import type { ConfigContext, ExpoConfig } from 'expo/config';

/* Build-side pieces of P23: the release signing plugin and the version numbers in app.config.ts. */

const { addReleaseSigning, MARKER } = require('../../../../plugins/with-release-signing') as {
  addReleaseSigning: (contents: string) => string;
  MARKER: string;
};

// The shape npx expo prebuild generates for android/app/build.gradle (SDK 57).
const TEMPLATE = `android {
    defaultConfig {
        versionCode 1
    }
    signingConfigs {
        debug {
            storeFile file('debug.keystore')
            storePassword 'android'
            keyAlias 'androiddebugkey'
            keyPassword 'android'
        }
    }
    buildTypes {
        debug {
            signingConfig signingConfigs.debug
        }
        release {
            // Caution! In production, you need to generate your own keystore file.
            signingConfig signingConfigs.debug
            minifyEnabled enableProguardInReleaseBuilds
        }
    }
}
`;

describe('with-release-signing', () => {
  it('signs release with the key from the environment, keeping debug as the fallback', () => {
    const out = addReleaseSigning(TEMPLATE);
    expect(out).toContain(MARKER);
    expect(out).toContain("storeFile file(System.getenv('ANDROID_KEYSTORE_FILE'))");
    expect(out).toContain("signingConfig System.getenv('ANDROID_KEYSTORE_FILE') ? signingConfigs.release : signingConfigs.debug");
    // debug builds still sign with the debug keystore
    expect(out).toMatch(/debug \{\s+signingConfig signingConfigs\.debug/);
    // no secret value is written into the file
    expect(out).not.toMatch(/storePassword '(?!android')/);
  });

  it('is idempotent and refuses an unknown template', () => {
    const once = addReleaseSigning(TEMPLATE);
    expect(addReleaseSigning(once)).toBe(once);
    expect(() => addReleaseSigning('android { }')).toThrow(/signingConfigs/);
  });
});

describe('app.config.ts version numbers', () => {
  const original = process.env.APP_BUILD_NUMBER;
  afterEach(() => {
    if (original === undefined) delete process.env.APP_BUILD_NUMBER;
    else process.env.APP_BUILD_NUMBER = original;
  });

  function load(): ExpoConfig {
    let result: ExpoConfig | undefined;
    jest.isolateModules(() => {
      const factory = require('../../../../app.config').default as (context: ConfigContext) => ExpoConfig;
      result = factory({ config: {} } as ConfigContext);
    });
    return result!;
  }

  it('takes versionName from package.json and versionCode from APP_BUILD_NUMBER', () => {
    process.env.APP_BUILD_NUMBER = '42';
    const config = load();
    expect(config.version).toBe(require('../../../../package.json').version);
    expect(config.android?.versionCode).toBe(42);
    expect(config.extra?.buildNumber).toBe(42);
  });

  it('defaults to build 1 and rejects a malformed number', () => {
    delete process.env.APP_BUILD_NUMBER;
    expect(load().android?.versionCode).toBe(1);
    process.env.APP_BUILD_NUMBER = '1.5';
    expect(() => load()).toThrow(/APP_BUILD_NUMBER/);
  });
});
