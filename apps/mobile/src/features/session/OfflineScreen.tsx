import { useState } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { bootstrap, signOut } from '@/session/session';
import { Button } from '@/ui/Button';
import { ErrorState } from '@/ui/States';
import { colors } from '@/ui/theme';

/** A saved session exists but the server could not be reached at start: retry without losing it. */
export function OfflineScreen() {
  const insets = useSafeAreaInsets();
  const [busy, setBusy] = useState(false);
  return (
    <View style={{ flex: 1, justifyContent: 'center', backgroundColor: colors.background, paddingBottom: insets.bottom + 16, paddingHorizontal: 20 }}>
      <ErrorState
        offline
        message="Không kết nối được máy chủ. Phiên đăng nhập của bạn vẫn được giữ."
        onRetry={() => {
          setBusy(true);
          void bootstrap().finally(() => setBusy(false));
        }}
      />
      <Button title="Đăng xuất" kind="ghost" loading={busy} onPress={() => void signOut()} />
    </View>
  );
}
