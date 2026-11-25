import { FadeInDown } from 'react-native-reanimated';

/** Enter animation for content blocks: fade + 12 px slide, staggered by index. Reduced motion is honoured by Reanimated. */
export const enter = (index = 0) => FadeInDown.duration(320).delay(60 * index).withInitialValues({ transform: [{ translateY: 12 }] });
