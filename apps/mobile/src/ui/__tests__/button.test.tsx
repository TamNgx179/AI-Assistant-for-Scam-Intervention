import { screen } from '@testing-library/react-native';
import { Wallet } from 'lucide-react-native';
import { Platform } from 'react-native';
import { renderScreen } from '@/test/render';
import { Button } from '../Button';
describe('Button label', () => {
  // P22 AC-3 / EC-4: a label is never split onto a hidden second line (Android showed "Về" for "Về ví")
  it('keeps the label on one shrinkable line next to an icon, with the full text as its name', async () => {
    await renderScreen(<Button title="Về ví" kind="secondary" icon={<Wallet size={18} />} style={{ flex: 1 }} onPress={() => undefined} />);
    const label = screen.getByText('Về ví');
    expect(label.props.numberOfLines).toBe(1);
    expect(label.props.textBreakStrategy).toBe('simple');
    expect(label.props.style).toEqual(expect.arrayContaining([expect.objectContaining({ flexShrink: 1 })]));
    expect(screen.getByRole('button', { name: 'Về ví' })).toBeTruthy();
  });

  /* P23c: "Về ví" still lost its last word after a re-layout of a mounted screen. On Android the label
     ends with a hair space (a line-end space that may hang past the width) so the words never wrap;
     the accessible name stays the plain title. */
  it.each([
    ['android', 'Về ví\u200A'],
    ['ios', 'Về ví'],
  ] as const)('renders the label on %s', async (os, expected) => {
    const original = Platform.OS;
    Object.defineProperty(Platform, 'OS', { value: os, configurable: true });
    try {
      await renderScreen(<Button title="Về ví" kind="secondary" icon={<Wallet size={18} />} onPress={() => undefined} />);
      expect(screen.getByRole('button', { name: 'Về ví' })).toBeTruthy();
      expect(screen.getByText(expected, { normalizer: (text) => text })).toBeTruthy();
      expect(screen.getByText('Về ví')).toBeTruthy();
    } finally {
      Object.defineProperty(Platform, 'OS', { value: original, configurable: true });
    }
  });
});
