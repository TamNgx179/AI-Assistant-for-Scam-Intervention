import { fireEvent, render, screen } from '@testing-library/react-native';
import { useState } from 'react';


import { OtpInput } from '../OtpInput';

function Harness({ onComplete }: { onComplete: (value: string) => void }) {
  const [value, setValue] = useState('');
  return <OtpInput value={value} onChange={setValue} onComplete={onComplete} />;
}

describe('OtpInput', () => {
  it('shows one digit per box, ignores non-digits and completes once when pasted whole', async () => {
    const onComplete = jest.fn();
    await render(<Harness onComplete={onComplete} />);
    const input = screen.getByLabelText('Mã OTP');

    await fireEvent.changeText(input, '12');
    // The boxes are hidden from screen readers (the input itself is labelled), so include hidden elements.
    expect(screen.getByText('1', { includeHiddenElements: true })).toBeTruthy();
    expect(screen.getByText('2', { includeHiddenElements: true })).toBeTruthy();
    expect(onComplete).not.toHaveBeenCalled();

    // Paste of a code with spaces / dashes, longer than 6: kept to the first 6 digits.
    await fireEvent.changeText(input, '98 76-54 321');
    expect(input.props.value).toBe('987654');
    expect(onComplete).toHaveBeenCalledTimes(1);
    expect(onComplete).toHaveBeenCalledWith('987654');

    await fireEvent.changeText(input, '987654');
    expect(onComplete).toHaveBeenCalledTimes(1);
  });

  it('announces the error', async () => {
    await render(<OtpInput value="123" onChange={() => undefined} error="Mã OTP sai hoặc đã hết hạn." />);
    expect(screen.getByRole('alert')).toBeTruthy();
    expect(screen.getByLabelText('Mã OTP').props.accessibilityHint).toBe('Mã OTP sai hoặc đã hết hạn.');
  });
});
