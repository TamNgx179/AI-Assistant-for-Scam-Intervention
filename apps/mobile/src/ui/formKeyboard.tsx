import { createContext, useContext, type ReactNode } from 'react';
import { View, type LayoutChangeEvent } from 'react-native';

/**
 * Lets inputs and the primary button of a form report their position and focus to the screen that
 * scrolls them above the keyboard (see AuthLayout). Two contexts: the API never changes identity, so
 * fields register once; the keyboard flag changes on every show / hide.
 */
export interface FormKeyboard {
  fieldLayout: (id: string) => (event: LayoutChangeEvent) => void;
  fieldFocus: (id: string) => void;
  removeField: (id: string) => void;
  primaryLayout: (event: LayoutChangeEvent) => void;
}

export const FormKeyboardContext = createContext<FormKeyboard | null>(null);
export const KeyboardOpenContext = createContext(false);

/** Null outside a keyboard-aware form: inputs then simply get no auto-scroll. */
export function useFormKeyboard() {
  return useContext(FormKeyboardContext);
}

export function useKeyboardOpen() {
  return useContext(KeyboardOpenContext);
}

/** Wraps the primary action so the auto-scroll keeps it above the keyboard together with the fields. */
export function PrimaryAction({ children }: { children: ReactNode }) {
  const form = useFormKeyboard();
  return <View onLayout={form?.primaryLayout}>{children}</View>;
}

/** Content hidden while the keyboard is open (social sign-in, switch between login and register). */
export function WhenKeyboardClosed({ children }: { children: ReactNode }) {
  return useKeyboardOpen() ? null : <>{children}</>;
}
