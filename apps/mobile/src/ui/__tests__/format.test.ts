import { formatMoney, greeting, groupAccount, initials, maskAccount } from '../format';

// R-4
describe('format helpers', () => {
  it('formats VND with dot thousands', () => {
    expect(formatMoney(50_000_000)).toBe('50.000.000 ₫');
    expect(formatMoney(0)).toBe('0 ₫');
    expect(formatMoney(-1500)).toBe('-1.500 ₫');
  });

  it('groups and masks a 10-digit account', () => {
    expect(groupAccount('1234567890')).toBe('1234 567 890');
    expect(maskAccount('1234567890')).toBe('1234 ••• 890');
    expect(maskAccount('123')).toBe('123');
  });

  it('takes the last two words as initials, Vietnamese included', () => {
    expect(initials('Nguyễn Minh Tâm')).toBe('MT');
    expect(initials('  ánh ')).toBe('Á');
    expect(initials('')).toBe('?');
  });

  it('greets by hour', () => {
    expect(greeting(8)).toBe('Chào buổi sáng');
    expect(greeting(20)).toBe('Chào buổi tối');
  });
});
