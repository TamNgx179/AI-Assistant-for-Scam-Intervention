import * as ImageManipulator from 'expo-image-manipulator';
import * as ImagePicker from 'expo-image-picker';
import { router } from 'expo-router';
import { Camera, Trash2 } from 'lucide-react-native';
import { useState } from 'react';
import { Alert, StyleSheet, View } from 'react-native';

import { messageFor, messageForCode } from '@/api/messages';
import { applyServerErrors } from '@/features/auth/serverErrors';
import { UsernameField, useUsernameCheck } from '@/features/auth/UsernameField';
import { username as usernameRule } from '@/features/auth/validation';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { Card } from '@/ui/Card';
import { formatDate } from '@/ui/format';
import { Screen } from '@/ui/Screen';
import { Notice } from '@/ui/States';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors } from '@/ui/theme';

import { useFeatures } from '@/features/flags/useFeatures';
import { useMe, useRemoveAvatar, useSetAvatar, useSetUsername } from '../wallet/queries';

/** Picks a square photo from the library and shrinks it to 512 px on the phone; the server re-encodes it to a 256 px JPEG. */
async function pickSquarePhoto(): Promise<string | null> {
  const picked = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], allowsEditing: true, aspect: [1, 1], quality: 1 });
  const asset = picked.canceled ? null : picked.assets[0];
  if (!asset) return null;
  // PNG keeps transparency; the server flattens it on white (JPEG here would turn it black).
  const small = await ImageManipulator.manipulateAsync(asset.uri, [{ resize: { width: 512 } }], {
    format: ImageManipulator.SaveFormat.PNG,
    base64: true,
  });
  return small.base64 ?? null;
}

/** Edit avatar and username. A username changes at most once per 30 days (rule 3). */
export function EditProfileScreen() {
  const { data: me } = useMe();
  const setAvatar = useSetAvatar();
  const removeAvatar = useRemoveAvatar();
  const setUsername = useSetUsername();
  const [name, setName] = useState(me?.username ?? '');
  const [nameError, setNameError] = useState<string | undefined>();
  const [error, setError] = useState<string | null>(null);
  const check = useUsernameCheck(name, me?.username);
  const features = useFeatures();

  if (!me) return null;
  const lockedUntil = me.usernameChangeAvailableAt;
  const firstChoice = !me.username;
  const uploadOn = features.isOn('AVATAR_UPLOAD');
  // Choosing a first username always works; changing one can be switched off by an admin.
  const changeOff = !firstChoice && !features.isOn('USERNAME_CHANGE');
  const locked = !!lockedUntil || changeOff;

  const changePhoto = async () => {
    setError(null);
    try {
      const base64 = await pickSquarePhoto();
      if (!base64) return;
      setAvatar.mutate(base64, {
        onSuccess: () => toast('Đã cập nhật ảnh đại diện'),
        onError: (cause) => setError(messageFor(cause)),
      });
    } catch {
      setError('Không mở được ảnh này. Thử ảnh khác.');
    }
  };

  const confirmRemovePhoto = () =>
    Alert.alert('Gỡ ảnh đại diện?', 'Ảnh sẽ được thay bằng chữ cái đầu của username.', [
      { text: 'Huỷ', style: 'cancel' },
      {
        text: 'Gỡ ảnh',
        style: 'destructive',
        onPress: () =>
          removeAvatar.mutate(undefined, {
            onSuccess: () => toast('Đã gỡ ảnh đại diện'),
            onError: (cause) => setError(messageFor(cause)),
          }),
      },
    ]);

  const save = () => {
    setError(null);
    const parsed = usernameRule.safeParse(name);
    if (!parsed.success) {
      setNameError(messageForCode('USERNAME_INVALID'));
      return;
    }
    if (check === 'taken') {
      setNameError(messageForCode('USERNAME_TAKEN'));
      return;
    }
    const next = parsed.data;
    const apply = () =>
      setUsername.mutate(next, {
        onSuccess: () => {
          toast('Đã đổi username');
          router.back();
        },
        onError: (cause) => {
          const toField = ((_field: string, value: { message?: string }) => setNameError(value.message)) as never;
          const banner = applyServerErrors(cause, toField, ['username']);
          setError(banner);
        },
      });
    if (firstChoice) {
      apply();
      return;
    }
    Alert.alert(`Đổi thành @${next}?`, 'Sau khi đổi, 30 ngày nữa bạn mới đổi lại được. Username cũ được giữ 30 ngày để không ai mạo danh bạn.', [
      { text: 'Huỷ', style: 'cancel' },
      { text: 'Đổi username', onPress: apply },
    ]);
  };

  const unchanged = name.trim().replace(/^@/, '').toLowerCase() === (me.username ?? '');

  return (
    <Screen title="Chỉnh sửa thông tin" back>
      {error && <Notice tone="danger" message={error} />}
      <Card raised={2} style={styles.photoCard}>
        <Avatar name={me.username ?? me.email} uri={me.avatarUrl} size={96} />
        <View style={styles.photoButtons}>
          {uploadOn && (
            <Button
              title={me.avatarUrl ? 'Đổi ảnh' : 'Chọn ảnh'}
              kind="secondary"
              icon={<Camera size={18} color={colors.ink} />}
              loading={setAvatar.isPending}
              onPress={() => void changePhoto()}
              style={{ flex: 1 }}
            />
          )}
          {me.avatarUrl && (
            <Button
              title="Gỡ ảnh"
              kind="ghost"
              icon={<Trash2 size={18} color={colors.danger} />}
              loading={removeAvatar.isPending}
              onPress={confirmRemovePhoto}
              style={{ flex: 1 }}
            />
          )}
        </View>
        <Text variant="caption" color={colors.muted} center>
          {uploadOn
            ? 'Ảnh được cắt vuông và thu nhỏ. Thông tin vị trí trong ảnh được xoá.'
            : 'Đổi ảnh đại diện đang tạm tắt. Bạn thử lại sau nhé.'}
        </Text>
      </Card>

      <Text variant="label" color={colors.muted} style={styles.section} accessibilityRole="header">
        USERNAME
      </Text>
      {lockedUntil ? (
        <Notice tone="info" message={`Bạn vừa đổi username. Có thể đổi lại từ ngày ${formatDate(lockedUntil)}.`} />
      ) : changeOff ? (
        <Notice tone="info" message="Đổi username đang tạm tắt. Bạn thử lại sau nhé." />
      ) : (
        <Text variant="label" color={colors.muted} style={{ marginBottom: 12 }}>
          Username đổi được 1 lần mỗi 30 ngày. Username cũ được giữ 30 ngày để không ai mạo danh bạn.
        </Text>
      )}
      <UsernameField
        check={locked ? 'current' : check}
        editable={!locked}
        returnKeyType="done"
        onSubmitEditing={save}
        value={name}
        onChangeText={(value) => {
          setName(value);
          setNameError(undefined);
        }}
        error={nameError}
      />
      <Button title="Lưu username" onPress={save} loading={setUsername.isPending} disabled={locked || unchanged} />
    </Screen>
  );
}

const styles = StyleSheet.create({
  photoCard: { alignItems: 'center', gap: 14, marginTop: 4 },
  photoButtons: { flexDirection: 'row', gap: 12, alignSelf: 'stretch' },
  section: { marginTop: 22, marginBottom: 8, marginLeft: 4, letterSpacing: 0.6 },
});
