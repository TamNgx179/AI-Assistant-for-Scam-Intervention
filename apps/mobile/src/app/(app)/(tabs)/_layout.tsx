import { Tabs } from 'expo-router';

import { TabBar } from '@/features/wallet/TabBar';

export default function TabsLayout() {
  return (
    <Tabs tabBar={(props) => <TabBar {...props} />} screenOptions={{ headerShown: false }}>
      {/* Two tabs, the raised scan action in the middle, two tabs: the bar stays balanced. */}
      <Tabs.Screen name="index" />
      <Tabs.Screen name="history" />
      <Tabs.Screen name="scan" />
      <Tabs.Screen name="payees" />
      <Tabs.Screen name="profile" />
    </Tabs>
  );
}
