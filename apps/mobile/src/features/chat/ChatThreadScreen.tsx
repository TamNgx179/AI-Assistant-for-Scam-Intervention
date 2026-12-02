import { useQuery } from '@tanstack/react-query';
import * as ImageManipulator from 'expo-image-manipulator';
import * as ImagePicker from 'expo-image-picker';
import { router, useLocalSearchParams } from 'expo-router';
import {
  ArrowDownLeft,
  ArrowUpRight,
  ChevronLeft,
  EllipsisVertical,
  ImagePlus,
  Plus,
  ReceiptText,
  RotateCw,
  SendHorizontal,
  ShieldAlert,
  Wallet,
  X,
} from 'lucide-react-native';
import { useState } from 'react';
import { Alert, FlatList, Image, KeyboardAvoidingView, Modal, Platform, Pressable, StyleSheet, TextInput, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import type { ChatMessage, Conversation } from '@/api/chatTypes';
import { messageFor } from '@/api/messages';
import type { Transfer } from '@/api/transferTypes';
import { fd } from '@/session/session';
import { useSession } from '@/session/store';
import { Avatar } from '@/ui/Avatar';
import { Button } from '@/ui/Button';
import { formatMoney } from '@/ui/format';
import { Text } from '@/ui/Text';
import { toast } from '@/ui/Toast';
import { colors, fonts, minTouch, radius } from '@/ui/theme';

import { transferLabels } from '../transfer/transferUi';
import { chatTime, peerName, useChatImage } from './chatUi';
import { type Pending, useThread } from './useThread';

const MAX_TEXT = 1000;
const REPORT_REASONS = ['Lừa đảo, giả mạo', 'Đòi chuyển tiền hoặc mã OTP', 'Tin nhắn làm phiền'];

type Item =
  | { key: string; at: string; type: 'message'; message: ChatMessage }
  | { key: string; at: string; type: 'pending'; pending: Pending }
  | { key: string; at: string; type: 'transfer'; transfer: Transfer };

function ImageBubble({ url, localUri, width, height }: { url?: string | null; localUri?: string; width?: number | null; height?: number | null }) {
  const remote = useChatImage(localUri ? null : url ?? null);
  const [open, setOpen] = useState(false);
  const uri = localUri ?? remote.data;
  const w = 220;
  const h = width && height ? Math.min(320, Math.round((w * height) / width)) : 220;
  return (
    <>
      <Pressable accessibilityRole="imagebutton" accessibilityLabel="Ảnh, bấm để xem lớn" onPress={() => uri && setOpen(true)}>
        {uri ? <Image source={{ uri }} style={{ width: w, height: h, borderRadius: radius.md }} accessible={false} />
          : <View style={[styles.imageLoading, { width: w, height: h }]} />}
      </Pressable>
      <Modal visible={open} transparent animationType="fade" onRequestClose={() => setOpen(false)}>
        <View style={styles.viewer}>
          <Pressable accessibilityRole="button" accessibilityLabel="Đóng ảnh" onPress={() => setOpen(false)} style={styles.viewerClose}>
            <X size={26} color={colors.white} />
          </Pressable>
          {uri ? <Image source={{ uri }} style={StyleSheet.absoluteFill} resizeMode="contain" accessible={false} /> : null}
        </View>
      </Modal>
    </>
  );
}

function TransferCard({ transfer, name }: { transfer: Transfer; name: string }) {
  const incoming = transfer.direction === 'IN';
  const Icon = incoming ? ArrowDownLeft : ArrowUpRight;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${incoming ? name + ' đã chuyển cho bạn' : 'Bạn đã chuyển'} ${formatMoney(transfer.amountMinor)}, ${transferLabels[transfer.status]}`}
      onPress={() => router.push({ pathname: '/transfers/[id]', params: { id: transfer.id } })}
      style={[styles.transfer, incoming ? styles.left : styles.right]}
    >
      <View style={[styles.transferIcon, { backgroundColor: incoming ? colors.successSoft : colors.primarySoft }]}>
        <Icon size={18} color={incoming ? colors.success : colors.primary} />
      </View>
      <View style={{ flexShrink: 1 }}>
        <Text variant="label" color={colors.muted}>{incoming ? 'Nhận tiền' : 'Chuyển tiền'}</Text>
        <Text variant="heading">{formatMoney(transfer.amountMinor)}</Text>
        <Text variant="caption" color={transfer.status === 'RELEASED' ? colors.success : colors.accentInk}>
          {incoming && transfer.status === 'RELEASED' ? 'Đã nhận' : transferLabels[transfer.status]}
        </Text>
        {transfer.note ? <Text variant="caption" color={colors.muted} numberOfLines={2}>{transfer.note}</Text> : null}
      </View>
    </Pressable>
  );
}

function Bubble({ mine, children, at, footer, bare = false }: { mine: boolean; children: React.ReactNode; at: string; footer?: React.ReactNode; bare?: boolean }) {
  return (
    <View style={[styles.bubbleWrap, mine ? styles.right : styles.left]}>
      {/* Pictures stand on their own, without the coloured bubble around them. */}
      {bare ? children : <View style={[styles.bubble, mine ? styles.mine : styles.theirs]}>{children}</View>}
      <Text variant="caption" color={colors.subtle} style={{ alignSelf: mine ? 'flex-end' : 'flex-start' }}>
        {chatTime(at)}
      </Text>
      {footer}
    </View>
  );
}

function Warning({ onReport, onBlock }: { onReport: () => void; onBlock: () => void }) {
  return (
    <View style={styles.warning} accessibilityRole="alert">
      <View style={{ flexDirection: 'row', gap: 8, alignItems: 'center' }}>
        <ShieldAlert size={20} color={colors.danger} />
        <Text variant="bodyStrong" color={colors.danger} style={{ flex: 1 }}>
          Cuộc trò chuyện có dấu hiệu lừa đảo
        </Text>
      </View>
      <Text variant="label" color={colors.ink}>
        Đừng chuyển tiền, đọc mã OTP hay mật khẩu theo yêu cầu. Hãy gọi lại người quen qua số bạn đã biết để xác minh.
      </Text>
      <View style={{ flexDirection: 'row', gap: 8 }}>
        <Pressable accessibilityRole="button" onPress={onReport} style={styles.warningButton}>
          <Text variant="label" color={colors.danger}>Báo cáo</Text>
        </Pressable>
        <Pressable accessibilityRole="button" onPress={onBlock} style={styles.warningButton}>
          <Text variant="label" color={colors.danger}>Chặn</Text>
        </Pressable>
      </View>
    </View>
  );
}

/**
 * One conversation (P18), MoMo-style: header with the peer, per-pair history and a menu; messages,
 * pictures and the pair's transfers in one timeline; a scam warning when the analysis says so; a
 * composer with "+" for a picture or a transfer to this person.
 */
export function ChatThreadScreen() {
  const { id } = useLocalSearchParams<{ id?: string }>();
  const insets = useSafeAreaInsets();
  const owner = useSession((s) => s.me?.id);
  const thread = useThread(id);
  const [text, setText] = useState('');
  const [tools, setTools] = useState(false);
  const [busy, setBusy] = useState(false);
  const conversation = thread.conversation;
  const account = conversation?.peer.accountNumber ?? null;
  const name = conversation ? peerName(conversation.peer) : '';

  const transfers = useQuery({
    queryKey: ['pair-transfers', owner, account],
    queryFn: ({ signal }) => fd.pairTransfers(account!, undefined, signal),
    enabled: !!owner && !!account,
    refetchInterval: thread.focused ? 15_000 : false,
  });

  const items: Item[] = [
    ...thread.messages.map((m) => ({ key: 'm' + m.id, at: m.createdAt, type: 'message' as const, message: m })),
    ...thread.pending.map((p) => ({ key: 'p' + p.clientMessageId, at: p.createdAt, type: 'pending' as const, pending: p })),
    ...(transfers.data?.items ?? []).map((t) => ({ key: 't' + t.id, at: t.createdAt, type: 'transfer' as const, transfer: t })),
  ].sort((a, b) => b.at.localeCompare(a.at));
  const lastMine = thread.messages.filter((m) => m.fromMe).reduce((max, m) => Math.max(max, m.seq), 0);

  const update = (value: Conversation) => thread.setConversation(value);

  const act = async (work: () => Promise<unknown>) => {
    if (busy) return;
    setBusy(true);
    try {
      await work();
    } catch (cause) {
      toast(messageFor(cause), 'danger');
    } finally {
      setBusy(false);
    }
  };

  const report = () => {
    if (!id) return;
    Alert.alert('Báo cáo cuộc trò chuyện', 'Chọn lý do. Secure Shark xem xét báo cáo, người kia không được thông báo.', [
      ...REPORT_REASONS.map((reason) => ({
        text: reason,
        onPress: () => void act(async () => {
          await fd.reportChat(id, reason);
          toast('Đã gửi báo cáo. Cảm ơn bạn');
        }),
      })),
      { text: 'Huỷ', style: 'cancel' as const },
    ]);
  };

  const block = () => {
    if (!id || !conversation) return;
    if (conversation.blockedByMe) {
      void act(async () => update(await fd.unblockChat(id)));
      return;
    }
    Alert.alert(`Chặn ${name}?`, 'Hai bên sẽ không nhắn tin được cho nhau. Lịch sử vẫn được giữ.', [
      { text: 'Huỷ', style: 'cancel' },
      { text: 'Chặn', style: 'destructive', onPress: () => void act(async () => update(await fd.blockChat(id))) },
    ]);
  };

  const menu = () => Alert.alert(name, undefined, [
    { text: 'Báo cáo lừa đảo', onPress: report },
    { text: conversation?.blockedByMe ? 'Bỏ chặn' : 'Chặn', style: conversation?.blockedByMe ? 'default' : 'destructive', onPress: block },
    { text: 'Đóng', style: 'cancel' },
  ]);

  const sendText = () => {
    const value = text.trim();
    if (!value || !conversation?.canSend) return;
    thread.send({ text: value });
    setText('');
  };

  const pickImage = async () => {
    setTools(false);
    try {
      const picked = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 1 });
      const asset = picked.canceled ? null : picked.assets?.[0];
      if (!asset) return;
      // PNG stays PNG so transparency reaches the server, which flattens it on white (a JPEG here would turn it black).
      const png = asset.mimeType === 'image/png' || asset.uri.toLowerCase().endsWith('.png');
      const small = await ImageManipulator.manipulateAsync(asset.uri, [{ resize: { width: Math.min(1280, asset.width || 1280) } }],
        { format: png ? ImageManipulator.SaveFormat.PNG : ImageManipulator.SaveFormat.JPEG, compress: 0.8, base64: true });
      if (!small.base64) throw new Error('no image data');
      thread.send({ imageBase64: small.base64, localUri: small.uri });
    } catch {
      toast('Chưa gửi được ảnh. Thử ảnh khác nhé', 'danger');
    }
  };

  const transfer = () => {
    setTools(false);
    if (account) router.push({ pathname: '/transfer/amount', params: { account } });
  };

  const renderItem = ({ item }: { item: Item }) => {
    if (item.type === 'transfer') return <TransferCard transfer={item.transfer} name={name} />;
    if (item.type === 'pending') {
      const p = item.pending;
      return (
        <Bubble mine bare={p.kind === 'IMAGE'} at={p.createdAt} footer={p.status === 'failed' ? (
          <Pressable accessibilityRole="button" accessibilityLabel="Gửi lại tin nhắn" onPress={() => thread.retry(p.clientMessageId)} style={styles.failed}>
            <RotateCw size={14} color={colors.danger} />
            <Text variant="caption" color={colors.danger}>{p.error ?? 'Chưa gửi được'} · Gửi lại</Text>
          </Pressable>
        ) : (
          <Text variant="caption" color={colors.subtle} style={{ alignSelf: 'flex-end' }}>Đang gửi…</Text>
        )}>
          {p.kind === 'TEXT' ? <Text color={colors.white}>{p.text}</Text> : <ImageBubble localUri={p.localUri} />}
        </Bubble>
      );
    }
    const m = item.message;
    return (
      <Bubble mine={m.fromMe} bare={m.kind === 'IMAGE'} at={m.createdAt} footer={m.fromMe && m.seq === lastMine && thread.peerReadSeq >= m.seq ? (
        <Text variant="caption" color={colors.muted} style={{ alignSelf: 'flex-end' }}>Đã xem</Text>
      ) : undefined}>
        {m.kind === 'TEXT' ? <Text color={m.fromMe ? colors.white : colors.ink} selectable>{m.text}</Text>
          : <ImageBubble url={m.imageUrl} width={m.width} height={m.height} />}
      </Bubble>
    );
  };

  const closed = conversation && !conversation.canSend;
  return (
    <KeyboardAvoidingView style={[styles.page, { paddingTop: insets.top }]} behavior={Platform.OS === 'ios' ? 'padding' : 'height'}>
      <View style={styles.header}>
        <Pressable accessibilityRole="button" accessibilityLabel="Quay lại" onPress={() => router.back()} style={styles.icon}>
          <ChevronLeft size={26} color={colors.ink} />
        </Pressable>
        {conversation ? <Avatar name={conversation.peer.username ?? account ?? '?'} uri={conversation.peer.avatarUrl} size={40} /> : null}
        <Text variant="heading" accessibilityRole="header" numberOfLines={1} style={{ flex: 1 }}>{name}</Text>
        {account ? (
          <Pressable accessibilityRole="button" accessibilityLabel="Lịch sử giao dịch với người này"
            onPress={() => router.push({ pathname: '/chat/transfers', params: { account, name } })} style={styles.icon}>
            <ReceiptText size={22} color={colors.ink} />
          </Pressable>
        ) : null}
        {conversation && !conversation.peer.deleted ? (
          <Pressable accessibilityRole="button" accessibilityLabel="Tuỳ chọn" onPress={menu} style={styles.icon}>
            <EllipsisVertical size={22} color={colors.ink} />
          </Pressable>
        ) : null}
      </View>
      {conversation && (conversation.risk === 'HIGH' || conversation.risk === 'MEDIUM') ? <Warning onReport={report} onBlock={block} /> : null}
      <FlatList
        inverted
        data={items}
        keyExtractor={(item) => item.key}
        renderItem={renderItem}
        contentContainerStyle={styles.list}
        onEndReached={() => void thread.loadOlder()}
        onEndReachedThreshold={0.3}
        keyboardShouldPersistTaps="handled"
        ListEmptyComponent={thread.loading ? undefined : (
          <View style={styles.empty}>
            <Text center color={colors.muted}>{thread.error || 'Gửi lời chào để bắt đầu trò chuyện.'}</Text>
          </View>
        )}
      />
      {closed ? (
        <View style={[styles.closed, { paddingBottom: insets.bottom + 12 }]}>
          <Text center color={colors.muted}>
            {conversation.peer.deleted ? 'Tài khoản này không còn tồn tại.' : conversation.blockedByMe ? 'Bạn đã chặn người này.' : 'Không thể nhắn tin cho người này.'}
          </Text>
          {conversation.blockedByMe ? <Button title="Bỏ chặn" kind="secondary" loading={busy} onPress={block} /> : null}
        </View>
      ) : (
        <View style={[styles.composerWrap, { paddingBottom: insets.bottom + 8 }]}>
          {tools ? (
            <View style={styles.tools}>
              <Pressable accessibilityRole="button" onPress={() => void pickImage()} style={styles.tool}>
                <ImagePlus size={20} color={colors.primary} />
                <Text variant="label">Ảnh</Text>
              </Pressable>
              <Pressable accessibilityRole="button" disabled={!account} onPress={transfer} style={styles.tool}>
                <Wallet size={20} color={colors.primary} />
                <Text variant="label">Chuyển tiền</Text>
              </Pressable>
            </View>
          ) : null}
          <View style={styles.composer}>
            <Pressable accessibilityRole="button" accessibilityLabel={tools ? 'Đóng tiện ích' : 'Thêm ảnh hoặc chuyển tiền'}
              accessibilityState={{ expanded: tools }} onPress={() => setTools((v) => !v)} style={styles.plus}>
              {tools ? <X size={22} color={colors.primary} /> : <Plus size={22} color={colors.primary} />}
            </Pressable>
            <TextInput
              accessibilityLabel="Tin nhắn"
              placeholder="Nhập tin nhắn"
              placeholderTextColor={colors.subtle}
              value={text}
              onChangeText={setText}
              maxLength={MAX_TEXT}
              multiline
              editable={!!conversation}
              style={styles.input}
            />
            <Pressable accessibilityRole="button" accessibilityLabel="Gửi" accessibilityState={{ disabled: !text.trim() }}
              disabled={!text.trim()} onPress={sendText} style={[styles.send, !text.trim() && { opacity: 0.4 }]}>
              <SendHorizontal size={20} color={colors.white} />
            </Pressable>
          </View>
        </View>
      )}
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: colors.background },
  header: { flexDirection: 'row', alignItems: 'center', gap: 8, minHeight: 56, paddingLeft: 4, paddingRight: 8,
    borderBottomWidth: StyleSheet.hairlineWidth, borderBottomColor: colors.border, backgroundColor: colors.surface },
  icon: { width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center' },
  list: { paddingHorizontal: 16, paddingVertical: 12, gap: 10, flexGrow: 1 },
  empty: { flex: 1, justifyContent: 'center', transform: [{ scaleY: -1 }], paddingVertical: 40 },
  left: { alignSelf: 'flex-start' },
  right: { alignSelf: 'flex-end' },
  bubbleWrap: { maxWidth: '80%', gap: 2 },
  bubble: { paddingHorizontal: 14, paddingVertical: 10, borderRadius: 18 },
  mine: { backgroundColor: colors.primary, borderBottomRightRadius: 6 },
  theirs: { backgroundColor: colors.surface, borderBottomLeftRadius: 6, borderWidth: StyleSheet.hairlineWidth, borderColor: colors.border },
  failed: { flexDirection: 'row', alignItems: 'center', gap: 4, alignSelf: 'flex-end', minHeight: 32 },
  imageLoading: { borderRadius: radius.md, backgroundColor: colors.border },
  viewer: { flex: 1, backgroundColor: 'rgba(0,0,0,0.92)' },
  viewerClose: { position: 'absolute', top: 40, right: 12, zIndex: 2, width: minTouch, height: minTouch, alignItems: 'center', justifyContent: 'center' },
  transfer: { flexDirection: 'row', gap: 12, alignItems: 'center', maxWidth: '80%', padding: 14, borderRadius: radius.lg,
    backgroundColor: colors.surface, borderWidth: 1, borderColor: colors.border },
  transferIcon: { width: 36, height: 36, borderRadius: 18, alignItems: 'center', justifyContent: 'center' },
  warning: { margin: 12, padding: 12, gap: 8, borderRadius: radius.md, backgroundColor: colors.dangerSoft },
  warningButton: { minHeight: 36, paddingHorizontal: 14, justifyContent: 'center', borderRadius: radius.pill, borderWidth: 1, borderColor: colors.danger, backgroundColor: colors.surface },
  closed: { gap: 10, paddingHorizontal: 20, paddingTop: 12, backgroundColor: colors.surface, borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: colors.border },
  composerWrap: { paddingHorizontal: 12, paddingTop: 8, gap: 8, backgroundColor: colors.surface, borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: colors.border },
  tools: { flexDirection: 'row', gap: 12 },
  tool: { flexDirection: 'row', alignItems: 'center', gap: 6, minHeight: 40, paddingHorizontal: 14, borderRadius: radius.pill, backgroundColor: colors.primarySoft },
  composer: { flexDirection: 'row', alignItems: 'flex-end', gap: 8 },
  plus: { width: 40, height: 40, borderRadius: 20, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft },
  input: { flex: 1, maxHeight: 120, minHeight: 40, paddingHorizontal: 14, paddingVertical: 9, borderRadius: 20, backgroundColor: colors.background,
    fontFamily: fonts.regular, fontSize: 15, color: colors.ink },
  send: { width: 40, height: 40, borderRadius: 20, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary },
});
