import { Platform, type ViewStyle } from 'react-native';

/**
 * Design tokens. Palette P1 "Ocean Coral" (Figma color combination #29 California beaches):
 * trust blue as primary, coral as the warm accent. Contrast checked: white on primary 5.1:1,
 * ink on background 15.3:1, muted on white 5.6:1, ink on accent 8.4:1.
 */
export const colors = {
  primary: '#1F5EFF',
  primaryDark: '#0B2E8A',
  primaryDeep: '#071E5C',
  primarySoft: '#E6EEFF',
  background: '#F4F7FF',
  surface: '#FFFFFF',
  ink: '#0B1B3F',
  muted: '#56688F',
  subtle: '#8A99B8',
  border: '#E3E9F6',
  accent: '#FF9F6E',
  accentSoft: '#FFF0E8',
  accentInk: '#9A3D12',
  success: '#0F9D6E',
  successSoft: '#E6F7F0',
  danger: '#D92D3A',
  dangerSoft: '#FDECEE',
  violet: '#6D4AE8',
  violetSoft: '#F0ECFF',
  teal: '#0B8F8A',
  tealSoft: '#E1F6F5',
  white: '#FFFFFF',
} as const;

/** Header / hero gradient, top-left to bottom-right. */
export const heroGradient = ['#3B7BFF', '#1F5EFF', '#0B2E8A'] as const;

export const radius = { sm: 12, md: 16, lg: 20, xl: 28, pill: 999 } as const;
export const space = { xs: 4, sm: 8, md: 12, lg: 16, xl: 20, xxl: 24, xxxl: 32 } as const;

export const fonts = {
  regular: 'BeVietnamPro_400Regular',
  medium: 'BeVietnamPro_500Medium',
  semibold: 'BeVietnamPro_600SemiBold',
  bold: 'BeVietnamPro_700Bold',
} as const;

/** Soft, low shadow that only separates a layer from the background. */
export function elevation(level: 1 | 2 | 3 = 1): ViewStyle {
  const blur = [0, 10, 18, 28][level];
  const y = [0, 3, 6, 12][level];
  const opacity = [0, 0.06, 0.09, 0.14][level];
  if (Platform.OS === 'android') {
    return { elevation: level * 2, shadowColor: colors.primaryDark };
  }
  return { shadowColor: colors.primaryDark, shadowOpacity: opacity, shadowRadius: blur / 2, shadowOffset: { width: 0, height: y } };
}

export const minTouch = 48;
