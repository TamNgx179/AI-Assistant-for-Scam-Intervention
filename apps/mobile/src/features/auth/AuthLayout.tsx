import { LinearGradient } from 'expo-linear-gradient';
import { router } from 'expo-router';
import { ChevronLeft } from 'lucide-react-native';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import {
  Image,
  Keyboard,
  KeyboardAvoidingView,
  Pressable,
  ScrollView,
  StyleSheet,
  View,
  useWindowDimensions, type ScrollViewInstance } from 'react-native';
import Animated, { FadeIn } from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { FormKeyboardContext, KeyboardOpenContext, type FormKeyboard } from '@/ui/formKeyboard';
import { KEYBOARD_BEHAVIOR } from '@/ui/Screen';
import { Text } from '@/ui/Text';
import { colors, heroGradient, minTouch, radius } from '@/ui/theme';

const SHARK = require('../../../assets/auth/shark-hero.png');

type Frame = { y: number; height: number };

/**
 * Keyboard behaviour shared by every auth form (githot-lens pattern, the usual mobile convention):
 * when the keyboard opens, scroll so the whole field group and the primary button are visible; if
 * they do not fit, keep the focused field just below the top. Secondary content (social sign-in,
 * "no account yet?") hides while typing, and the page returns to the top when the keyboard closes.
 */
export { PrimaryAction, WhenKeyboardClosed } from '@/ui/formKeyboard';

export interface AuthLayoutProps {
  title: string;
  subtitle?: string;
  back?: boolean;
  /** Replaces the default back (router.back), e.g. to go to the previous step of a multi-step form. */
  onBack?: () => void;
  /** Shorter hero and tighter spacing so the whole form (with Google and "Đăng ký") fits one 360x640 dp screen. */
  compact?: boolean;
  children: ReactNode;
}

/**
 * Githot-lens auth layout: a fixed-height hero (brand gradient with the shark on the right), then a
 * white sheet with large top corners that overlaps it. The hero height never changes with the
 * keyboard, so fields do not jump under the user's finger.
 */
export function AuthLayout({ title, subtitle, back, onBack, compact = false, children }: AuthLayoutProps) {
  const insets = useSafeAreaInsets();
  const { height } = useWindowDimensions();
  const heroHeight = compact ? Math.max(140, Math.min(240, height * 0.24)) : Math.max(230, Math.min(320, height * 0.36));

  const [keyboardOpen, setKeyboardOpen] = useState(Keyboard.isVisible());
  const scroll = useRef<ScrollViewInstance>(null);
  const viewport = useRef(0);
  const sheetTop = useRef(0);
  const bodyTop = useRef(0);
  const fields = useRef<Record<string, Frame>>({});
  const focused = useRef<string | null>(null);
  const primaryBottom = useRef(0);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  // The page draws under the status bar (edge-to-edge), so keep scrolled content below it.
  const topInset = useRef(insets.top);
  topInset.current = insets.top;
  const open = useRef(keyboardOpen);

  const reveal = useCallback(() => {
    clearTimeout(timer.current);
    const id = focused.current;
    if (!open.current || !id) return;
    // Let Android finish its own resize/scroll for the focused input before positioning.
    timer.current = setTimeout(() => {
      const frames = Object.values(fields.current);
      const active = fields.current[id];
      if (!frames.length || !active) return;
      const formTop = sheetTop.current + bodyTop.current;
      const first = Math.min(...frames.map((frame) => frame.y));
      const last = Math.max(primaryBottom.current, ...frames.map((frame) => frame.y + frame.height));
      const visible = viewport.current - topInset.current;
      const fitsWithButton = last - first + 16 <= visible;
      const target = formTop + (fitsWithButton ? first : active.y) - 8 - topInset.current;
      scroll.current?.scrollTo({ y: Math.max(0, target), animated: false });
    }, 180);
  }, []);

  useEffect(() => {
    const show = Keyboard.addListener('keyboardDidShow', () => {
      open.current = true;
      setKeyboardOpen(true);
      reveal();
    });
    const hide = Keyboard.addListener('keyboardDidHide', () => {
      open.current = false;
      setKeyboardOpen(false);
      clearTimeout(timer.current);
      scroll.current?.scrollTo({ y: 0, animated: false });
    });
    return () => {
      show.remove();
      hide.remove();
      clearTimeout(timer.current);
    };
  }, [reveal]);

  const form = useMemo<FormKeyboard>(
    () => ({
      fieldLayout: (id) => (event) => {
        const { y, height: h } = event.nativeEvent.layout;
        fields.current[id] = { y, height: h };
        if (focused.current === id) reveal();
      },
      fieldFocus: (id) => {
        focused.current = id;
        reveal();
      },
      removeField: (id) => {
        delete fields.current[id];
        if (focused.current === id) focused.current = null;
      },
      primaryLayout: (event) => {
        const { y, height: h } = event.nativeEvent.layout;
        primaryBottom.current = y + h;
        reveal();
      },
    }),
    [reveal],
  );

  return (
    <FormKeyboardContext.Provider value={form}>
      <KeyboardOpenContext.Provider value={keyboardOpen}>
        <KeyboardAvoidingView style={styles.page} behavior={KEYBOARD_BEHAVIOR}>
          <ScrollView
            ref={scroll}
            style={{ flex: 1 }}
            contentContainerStyle={{ flexGrow: 1 }}
            keyboardShouldPersistTaps="handled"
            keyboardDismissMode="none"
            showsVerticalScrollIndicator={false}
            bounces={false}
            onLayout={(event) => {
              viewport.current = event.nativeEvent.layout.height;
              reveal();
            }}
          >
            <LinearGradient
              colors={heroGradient}
              start={{ x: 0, y: 0 }}
              end={{ x: 1, y: 1 }}
              style={[styles.hero, { height: heroHeight, paddingTop: insets.top + 12 }]}
            >
              <View style={styles.brandRow}>
                {back || onBack ? (
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel="Quay lại"
                    onPress={onBack ?? (() => router.back())}
                    style={styles.back}
                  >
                    <ChevronLeft size={24} color={colors.white} />
                  </Pressable>
                ) : null}
              </View>
              {/* Decorative: transparent artwork on the existing gradient, never focusable. */}
              <Animated.View
                entering={FadeIn.duration(450)}
                pointerEvents="none"
                accessibilityElementsHidden
                importantForAccessibility="no-hide-descendants"
                // Never under the status bar icons: the compact hero is short enough for that to happen.
                style={[styles.art, { height: Math.min(heroHeight * 0.72, heroHeight - insets.top - 30 - 6) }]}
              >
                <Image source={SHARK} resizeMode="contain" style={styles.shark} accessible={false} />
              </Animated.View>
            </LinearGradient>
            <View
              onLayout={(event) => {
                sheetTop.current = event.nativeEvent.layout.y;
              }}
              style={[styles.sheet, compact && { paddingTop: 22 }, { paddingBottom: insets.bottom + (compact ? 8 : 24) }]}
            >
              <Text variant="title" accessibilityRole="header">
                {title}
              </Text>
              {subtitle ? (
                <Text variant="body" color={colors.muted} style={{ marginTop: 6 }}>
                  {subtitle}
                </Text>
              ) : null}
              <View
                onLayout={(event) => {
                  bodyTop.current = event.nativeEvent.layout.y;
                }}
                style={{ marginTop: compact ? 14 : 22 }}
              >
                {children}
              </View>
            </View>
          </ScrollView>
          {/* While typing the form is scrolled under the (edge-to-edge) status bar: give it a backdrop. */}
          {keyboardOpen ? <View pointerEvents="none" style={[styles.statusBackdrop, { height: insets.top }]} /> : null}
        </KeyboardAvoidingView>
      </KeyboardOpenContext.Provider>
    </FormKeyboardContext.Provider>
  );
}

/** "Hoặc tiếp tục với" divider between the form and social sign-in. */
export function Divider({ label }: { label: string }) {
  return (
    <View style={styles.divider}>
      <View style={styles.line} />
      <Text variant="caption" color={colors.muted}>
        {label}
      </Text>
      <View style={styles.line} />
    </View>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.primaryDark },
  hero: { paddingHorizontal: 20, overflow: 'hidden' },
  brandRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
    minHeight: minTouch,
  },
  back: {
    width: minTouch,
    height: minTouch,
    alignItems: 'center',
    justifyContent: 'center',
    marginLeft: -12,
  },
  art: { position: 'absolute', right: 8, bottom: 30, aspectRatio: 733 / 798 },
  shark: { width: '100%', height: '100%' },
  sheet: {
    flexGrow: 1,
    marginTop: -28,
    backgroundColor: colors.surface,
    borderTopLeftRadius: radius.xl,
    borderTopRightRadius: radius.xl,
    paddingHorizontal: 24,
    paddingTop: 28,
  },
  statusBackdrop: { position: 'absolute', top: 0, left: 0, right: 0, backgroundColor: colors.surface },
  divider: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    marginVertical: 14,
  },
  line: { flex: 1, height: 1, backgroundColor: colors.border },
});
