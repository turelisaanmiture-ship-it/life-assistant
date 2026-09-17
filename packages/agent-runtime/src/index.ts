export interface AgentMessage {
  role: "user" | "assistant" | "system";
  content: string;
}

export interface AgentInput {
  userId: string;
  messages: AgentMessage[];
}

export interface AgentToolCall {
  name: string;
  arguments: unknown;
}

export interface AgentResponse {
  message: string;
  toolCalls: AgentToolCall[];
}

export interface AgentRuntime {
  chat(input: AgentInput): Promise<AgentResponse>;
}

export class AgentRuntimeUnavailable implements AgentRuntime {
  async chat(): Promise<AgentResponse> {
    throw new Error("Agent runtime is not configured yet");
  }
}
