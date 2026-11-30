let generation = 0;
export const sessionEpoch = () => generation;
export const advanceSession = () => ++generation;
