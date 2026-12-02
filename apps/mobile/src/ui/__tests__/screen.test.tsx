import { Platform, Text } from 'react-native';

import { renderScreen } from '@/test/render';

/* P23c: React Native 0.86 runs edge-to-edge, so Android does not resize the window for the keyboard;
   Screen must avoid it with padding (not height, which left an empty band after the keyboard closed). */
const behaviours: (string | undefined)[] = [];
jest.mock('react-native/Libraries/Components/Keyboard/KeyboardAvoidingView', () => {
  const React = require('react');
  const { View } = require('react-native');
  const Fake = ({ behavior, ...props }: { behavior?: string }) => {
    behaviours.push(behavior);
    return React.createElement(View, props);
  };
  return { __esModule: true, default: Fake };
});

// eslint-disable-next-line import/first
import { KEYBOARD_BEHAVIOR, Screen } from '../Screen';

describe('Screen keyboard avoidance', () => {
  beforeEach(() => {
    behaviours.length = 0;
  });

  it.each(['android', 'ios'] as const)('uses padding on %s', async (os) => {
    const original = Platform.OS;
    Object.defineProperty(Platform, 'OS', { value: os, configurable: true });
    try {
      await renderScreen(
        <Screen title="Chuyển tiền">
          <Text>nội dung</Text>
        </Screen>,
      );
      expect(behaviours.length).toBeGreaterThan(0);
      expect(new Set(behaviours)).toEqual(new Set(['padding']));
    } finally {
      Object.defineProperty(Platform, 'OS', { value: original, configurable: true });
    }
  });

  it('exports the same behaviour for the auth layout', () => {
    expect(KEYBOARD_BEHAVIOR).toBe('padding');
  });
});
