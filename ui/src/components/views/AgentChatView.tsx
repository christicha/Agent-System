import React, { useCallback, useEffect, useRef, useState } from "react";
import { message as antdMessage } from "antd";
import { useLocation, useNavigate, useParams } from "react-router-dom";
import {
  createChatMessage,
  getChatMessagesBySessionId,
  getChatSession,
} from "../../api/api.ts";
import { useAgents } from "../../hooks/useAgents.ts";
import type { ChatMessageVO, SseMessage, SseMessageType } from "../../types";
import AgentChatHistory from "./agentChatView/AgentChatHistory.tsx";
import AgentChatInput from "./agentChatView/AgentChatInput.tsx";
import EmptyAgentChatView from "./agentChatView/EmptyAgentChatView.tsx";

interface InitChatState {
  init?: boolean;
  initMessage?: string;
  agentId?: string;
}

const AgentChatView: React.FC = () => {
  const { chatSessionId } = useParams<{ chatSessionId: string }>();
  const navigate = useNavigate();
  const location = useLocation();
  const initState = (location.state || {}) as InitChatState;
  const { agents } = useAgents();

  const [loading, setLoading] = useState(false);
  const [messages, setMessages] = useState<ChatMessageVO[]>([]);
  const [agentId, setAgentId] = useState("");
  const [displayAgentStatus, setDisplayAgentStatus] = useState(false);
  const [agentStatusText, setAgentStatusText] = useState("");
  const [agentStatusType, setAgentStatusType] = useState<SseMessageType | undefined>();
  const sentInitialMessageRef = useRef<string | null>(null);

  const addMessage = useCallback((message: ChatMessageVO) => {
    setMessages((prevMessages) => [...prevMessages, message]);
  }, []);

  const refreshMessages = useCallback(async () => {
    if (!chatSessionId) {
      return;
    }
    const resp = await getChatMessagesBySessionId(chatSessionId);
    setMessages(resp.chatMessages);
  }, [chatSessionId]);

  useEffect(() => {
    if (!chatSessionId) {
      setMessages([]);
      setAgentId("");
      return;
    }

    const sessionId = chatSessionId;

    async function loadSession() {
      try {
        const [messageResp, sessionResp] = await Promise.all([
          getChatMessagesBySessionId(sessionId),
          getChatSession(sessionId),
        ]);
        setMessages(messageResp.chatMessages);
        setAgentId(sessionResp.chatSession.agentId);
      } catch (error) {
        console.error("Failed to load chat session:", error);
        antdMessage.error("Failed to load chat session");
      }
    }

    loadSession();
  }, [chatSessionId]);

  const sendMessage = useCallback(
    async (rawMessage: string, explicitAgentId?: string) => {
      const content = rawMessage.trim();
      if (!content || !chatSessionId) {
        return;
      }

      const currentAgentId = explicitAgentId || agentId;
      if (!currentAgentId) {
        antdMessage.warning("会话智能体尚未加载完成，请稍后再试");
        return;
      }

      try {
        setLoading(true);
        await createChatMessage({
          agentId: currentAgentId,
          sessionId: chatSessionId,
          role: "user",
          content,
        });
        await refreshMessages();
      } catch (error) {
        console.error("Failed to send message:", error);
        antdMessage.error("发送消息失败，请检查后端日志或稍后重试");
      } finally {
        setLoading(false);
      }
    },
    [agentId, chatSessionId, refreshMessages],
  );

  useEffect(() => {
    if (!chatSessionId || !initState.init || !initState.initMessage) {
      return;
    }
    const messageKey = `${chatSessionId}:${initState.initMessage}`;
    if (sentInitialMessageRef.current === messageKey) {
      return;
    }
    const currentAgentId = initState.agentId || agentId;
    if (!currentAgentId) {
      return;
    }

    sentInitialMessageRef.current = messageKey;
    sendMessage(initState.initMessage, currentAgentId).then(() => {
      navigate(`/chat/${chatSessionId}`, { replace: true, state: null });
    });
  }, [agentId, chatSessionId, initState.agentId, initState.init, initState.initMessage, navigate, sendMessage]);

  useEffect(() => {
    if (!chatSessionId) {
      return;
    }

    const es = new EventSource(`http://localhost:8080/sse/connect/${chatSessionId}`);

    es.addEventListener("message", (event) => {
      try {
        const message = JSON.parse(event.data) as SseMessage;
        if (message.type === "AI_GENERATED_CONTENT") {
          if (message.payload.message) {
            addMessage(message.payload.message);
          }
        } else if (message.type === "AI_PLANNING") {
          setDisplayAgentStatus(true);
          setAgentStatusText(message.payload.statusText ?? "正在规划任务");
          setAgentStatusType("AI_PLANNING");
        } else if (message.type === "AI_THINKING") {
          setDisplayAgentStatus(true);
          setAgentStatusText(message.payload.statusText ?? "正在思考下一步");
          setAgentStatusType("AI_THINKING");
        } else if (message.type === "AI_EXECUTING") {
          setDisplayAgentStatus(true);
          setAgentStatusText(message.payload.statusText ?? "正在执行工具调用");
          setAgentStatusType("AI_EXECUTING");
        } else if (message.type === "AI_ERROR") {
          setDisplayAgentStatus(true);
          setAgentStatusText(message.payload.statusText ?? "Agent 执行失败");
          setAgentStatusType("AI_ERROR");
        } else if (message.type === "AI_DONE") {
          setDisplayAgentStatus(false);
          setAgentStatusText("");
          setAgentStatusType(undefined);
        }
      } catch (error) {
        console.error("Failed to parse SSE message:", error);
      }
    });

    es.addEventListener("init", (event) => {
      console.log("SSE connected:", event.data);
    });

    es.onerror = (error) => {
      console.error("SSE error:", error);
    };

    return () => {
      es.close();
    };
  }, [addMessage, chatSessionId]);

  if (!chatSessionId) {
    return <EmptyAgentChatView agents={agents} loading={loading} initialAgentId={initState.agentId} />;
  }

  return (
    <div className="flex flex-col h-full">
      <AgentChatHistory
        messages={messages}
        displayAgentStatus={displayAgentStatus}
        agentStatusText={agentStatusText}
        agentStatusType={agentStatusType}
      />
      <div className="border-t border-gray-200 p-4 bg-white">
        <AgentChatInput onSend={(message) => sendMessage(message)} loading={loading} />
      </div>
    </div>
  );
};

export default AgentChatView;
