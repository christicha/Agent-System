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
  const [nextCursor, setNextCursor] = useState<string | undefined>();
  const [hasMoreMessages, setHasMoreMessages] = useState(false);
  const [loadingMoreMessages, setLoadingMoreMessages] = useState(false);
  const sentInitialMessageRef = useRef<string | null>(null);

  const addMessage = useCallback((message: ChatMessageVO) => {
    setMessages((prevMessages) => {
      if (prevMessages.some((existing) => existing.id === message.id)) {
        return prevMessages;
      }
      return [...prevMessages, message];
    });
  }, []);

  const mergeMessages = useCallback(
    (current: ChatMessageVO[], incoming: ChatMessageVO[]) => {
      const byId = new Map<string, ChatMessageVO>();
      [...current, ...incoming].forEach((message) => byId.set(message.id, message));
      return Array.from(byId.values()).sort((left, right) => {
        const leftTime = left.createdAt ? Date.parse(left.createdAt) : Number.MAX_SAFE_INTEGER;
        const rightTime = right.createdAt ? Date.parse(right.createdAt) : Number.MAX_SAFE_INTEGER;
        if (leftTime !== rightTime) {
          return leftTime - rightTime;
        }
        return left.id.localeCompare(right.id);
      });
    },
    [],
  );

  const refreshLatestMessages = useCallback(async () => {
    if (!chatSessionId) {
      return;
    }
    const resp = await getChatMessagesBySessionId(chatSessionId, undefined, 20);
    setMessages((current) => mergeMessages(current, resp.chatMessages));
    setNextCursor((current) => current ?? resp.nextCursor);
    setHasMoreMessages((current) => current || resp.hasMore);
  }, [chatSessionId, mergeMessages]);

  const loadOlderMessages = useCallback(async () => {
    if (!chatSessionId || !nextCursor || !hasMoreMessages || loadingMoreMessages) {
      return;
    }
    try {
      setLoadingMoreMessages(true);
      const resp = await getChatMessagesBySessionId(chatSessionId, nextCursor, 20);
      setMessages((current) => mergeMessages(resp.chatMessages, current));
      setNextCursor(resp.nextCursor);
      setHasMoreMessages(resp.hasMore);
    } catch (error) {
      console.error("Failed to load older messages:", error);
      antdMessage.error("加载更早消息失败");
    } finally {
      setLoadingMoreMessages(false);
    }
  }, [
    chatSessionId,
    hasMoreMessages,
    loadingMoreMessages,
    mergeMessages,
    nextCursor,
  ]);

  useEffect(() => {
    if (!chatSessionId) {
      setMessages([]);
      setAgentId("");
      setNextCursor(undefined);
      setHasMoreMessages(false);
      return;
    }

    const sessionId = chatSessionId;

    async function loadSession() {
      try {
        const [messageResp, sessionResp] = await Promise.all([
          getChatMessagesBySessionId(sessionId, undefined, 20),
          getChatSession(sessionId),
        ]);
        setMessages(messageResp.chatMessages);
        setNextCursor(messageResp.nextCursor);
        setHasMoreMessages(messageResp.hasMore);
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
        await refreshLatestMessages();
      } catch (error) {
        console.error("Failed to send message:", error);
        antdMessage.error("发送消息失败，请检查后端日志或稍后重试");
      } finally {
        setLoading(false);
      }
    },
    [agentId, chatSessionId, refreshLatestMessages],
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
        hasMore={hasMoreMessages}
        loadingMore={loadingMoreMessages}
        onLoadMore={loadOlderMessages}
      />
      <div className="border-t border-gray-200 p-4 bg-white">
        <AgentChatInput onSend={(message) => sendMessage(message)} loading={loading} />
      </div>
    </div>
  );
};

export default AgentChatView;
