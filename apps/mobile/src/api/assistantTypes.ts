/** P19 assistant API shapes (mirror AssistantDtos on the platform). */
export interface AssistantMessage {
  id: string;
  seq: number;
  role: 'USER' | 'ASSISTANT';
  text: string;
  /** Answer written by the platform because the AI gave no usable answer. */
  fallback: boolean;
  suggestions: string[];
  clientMessageId: string | null;
  createdAt: string;
}

export interface AssistantExchange {
  question: AssistantMessage;
  answer: AssistantMessage;
}

export interface AssistantPage {
  items: AssistantMessage[];
  hasOlder: boolean;
}
