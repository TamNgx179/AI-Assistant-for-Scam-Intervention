import { router } from 'expo-router';
import { ChevronLeft } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { KeyboardAvoidingView, Pressable, RefreshControl, ScrollView, StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { Text } from './Text';
import { colors, minTouch } from './theme';

export interface ScreenProps {
  title?: string;
  back?: boolean;
  children: ReactNode;
  scroll?: boolean;
  refreshing?: boolean;
  onRefresh?: () => void;
  footer?: ReactNode;
}

/**
 * Keyboard avoidance for every page (P23c). React Native 0.86 runs edge-to-edge
 * (WindowCompat.setDecorFitsSystemWindows(false)), so Android no longer shrinks the window for the
 * keyboard (adjustResize has no effect) and this view is the only mechanism. "padding" only adds
 * bottom padding while the keyboard is up. "height" stored the first measured height and could
 * keep the page short after the keyboard closed, leaving an empty band and moving rows under the finger.
 */
export const KEYBOARD_BEHAVIOR = 'padding' as const;

/** Back without history (opened from a notification or a reloaded deep link) goes home instead of doing nothing. */
const goBack = () => (router.canGoBack() ? router.back() : router.replace('/'));

/** Standard page: safe area, optional back header, scrollable body that stays clear of the keyboard. */
export function Screen({ title, back, children, scroll = true, refreshing, onRefresh, footer }: ScreenProps) {
  const insets = useSafeAreaInsets();
  return (
    <KeyboardAvoidingView style={[styles.page, { paddingTop: insets.top }]} behavior={KEYBOARD_BEHAVIOR}>
      {(title || back) && (
        <View style={styles.header}>
          {back ? (
            <Pressable accessibilityRole="button" accessibilityLabel="Quay lại" onPress={goBack} style={styles.back}>
              <ChevronLeft size={26} color={colors.ink} />
            </Pressable>
          ) : (
            <View style={{ width: 20 }} />
          )}
          {title && (
            <Text variant="heading" accessibilityRole="header" style={{ flex: 1 }}>
              {title}
            </Text>
          )}
        </View>
      )}
      {scroll ? (
        <ScrollView
          style={{ flex: 1 }}
          contentContainerStyle={[styles.body, { paddingBottom: insets.bottom + 24 }]}
          keyboardShouldPersistTaps="handled"
          refreshControl={onRefresh ? <RefreshControl refreshing={!!refreshing} onRefresh={onRefresh} tintColor={colors.primary} colors={[colors.primary]} /> : undefined}
        >
          {children}
        </ScrollView>
      ) : (
        <View style={[styles.body, { flex: 1 }]}>{children}</View>
      )}
      {footer && <View style={[styles.footer, { paddingBottom: insets.bottom + 12 }]}>{footer}</View>}
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background },
  header: { flexDirection: 'row', alignItems: 'center', minHeight: 56, paddingRight: 16 },
  back: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center', marginLeft: 4 },
  body: { paddingHorizontal: 20, paddingTop: 8 },
  footer: { paddingHorizontal: 20, paddingTop: 12, backgroundColor: colors.background },
});
