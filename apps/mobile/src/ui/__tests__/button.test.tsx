import { screen } from '@testing-library/react-native';
import { Wallet } from 'lucide-react-native';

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
});
