import React, { useState, useRef, useEffect, useCallback } from "react";
import { Bubble } from "@ant-design/x";
import XMarkdown from "@ant-design/x-markdown";
import {
  message,
} from "antd";
import {
  ToolOutlined,
  CheckCircleOutlined,
  RobotOutlined,
  DownOutlined,
  RightOutlined,
} from "@ant-design/icons";
import type { ChatMessageVO, SseMessageType, ToolCall, ToolResponse } from "../../../types";
import { getAuthHeaders } from "../../../api/http";

interface AgentChatHistoryProps {
  messages: ChatMessageVO[];
  displayAgentStatus?: boolean;
  agentStatusText?: string;
  agentStatusType?: SseMessageType;
  hasMore?: boolean;
  loadingMore?: boolean;
  onLoadMore?: () => Promise<void>;
  scrollToBottomSignal?: number;
}

// 工具调用展示组件（简化版，用于 assistant 消息内）
const ToolCallDisplay: React.FC<{ toolCall: ToolCall }> = ({ toolCall }) => {
  let parsedArgs: Record<string, unknown> = {};
  try {
    parsedArgs = JSON.parse(toolCall.arguments) as Record<string, unknown>;
  } catch {
    // 如果解析失败，使用原始字符串
  }

  const argCount = Object.keys(parsedArgs).length;
  const argPreview = argCount > 0 
    ? Object.keys(parsedArgs).slice(0, 2).join(", ") + (argCount > 2 ? "..." : "")
    : toolCall.arguments.slice(0, 50) + (toolCall.arguments.length > 50 ? "..." : "");

  return (
    <div className="text-xs text-gray-500 flex items-center gap-1.5">
      <ToolOutlined className="text-blue-500" />
      <span className="font-mono text-blue-600">{toolCall.name}</span>
      {argPreview && (
        <>
          <span className="text-gray-400">·</span>
          <span className="text-gray-500 truncate max-w-[200px]">{argPreview}</span>
        </>
      )}
    </div>
  );
};

// 工具响应展示组件（可折叠）
const ToolResponseDisplay: React.FC<{ toolResponse: ToolResponse }> = ({
  toolResponse,
}) => {
  const [expanded, setExpanded] = useState(false);
  
  let parsedData: unknown = null;
  let isJson = false;
  let dataPreview = "";
  
  try {
    parsedData = JSON.parse(toolResponse.responseData);
    isJson = true;
    const jsonStr = JSON.stringify(parsedData);
    dataPreview = jsonStr.length > 100 ? jsonStr.slice(0, 100) + "..." : jsonStr;
  } catch {
    dataPreview = toolResponse.responseData.length > 100 
      ? toolResponse.responseData.slice(0, 100) + "..." 
      : toolResponse.responseData;
  }

  return (
    <div className="my-1.5 text-xs">
      <div 
        className="flex items-center gap-2 text-gray-500 cursor-pointer hover:text-gray-700 transition-colors"
        onClick={() => setExpanded(!expanded)}
      >
        {expanded ? (
          <DownOutlined className="text-gray-400" />
        ) : (
          <RightOutlined className="text-gray-400" />
        )}
        <CheckCircleOutlined className="text-green-500" />
        <span className="font-mono text-green-600">{toolResponse.name}</span>
        <span className="text-gray-400">·</span>
        <span className="text-gray-500 truncate flex-1">{dataPreview}</span>
      </div>
      {expanded && (
        <div className="ml-5 mt-1.5 p-2 bg-gray-50 rounded border border-gray-200">
          <div className="text-xs text-gray-600 font-mono">
            {isJson ? (
              <pre className="whitespace-pre-wrap break-words overflow-x-auto max-h-60 overflow-y-auto">
                {JSON.stringify(parsedData, null, 2)}
              </pre>
            ) : (
              <div className="whitespace-pre-wrap break-words">
                {toolResponse.responseData}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
};

const AgentChatHistory: React.FC<AgentChatHistoryProps> = ({
  messages,
  displayAgentStatus = false,
  agentStatusText = "",
  agentStatusType,
  hasMore = false,
  loadingMore = false,
  onLoadMore,
  scrollToBottomSignal = 0,
}) => {
  // 滚动容器引用
  const scrollContainerRef = useRef<HTMLDivElement>(null);
  // 是否允许自动滚动（用户是否接近底部）
  const [isNearBottom, setIsNearBottom] = useState(true);
  // 容错阈值（像素）
  const SCROLL_THRESHOLD = 20;
  // 上一次消息数量，用于检测新消息
  const prevMessagesLengthRef = useRef(messages.length);
  const loadMoreInFlightRef = useRef(false);

  const toApiDownloadUrl = useCallback((url: string) => {
    const sameOriginApiBase = `${window.location.origin}/api`;
    const toSameOriginSkillUrl = (pathname: string, search = "") => {
      const apiPath = pathname.startsWith("/api/")
        ? pathname.substring("/api".length)
        : pathname;
      return `${sameOriginApiBase}${apiPath}${search}`;
    };
    if (url.startsWith("artifact://")) {
      const payload = url.substring("artifact://".length);
      const firstSlash = payload.indexOf("/");
      const secondSlash = firstSlash >= 0 ? payload.indexOf("/", firstSlash + 1) : -1;
      if (firstSlash < 0 || secondSlash < 0) {
        return url;
      }
      const skillId = payload.substring(0, firstSlash);
      const runId = payload.substring(firstSlash + 1, secondSlash);
      const relativeFile = payload.substring(secondSlash + 1);
      return `${sameOriginApiBase}/skills/${skillId}/script-runs/${runId}/download?path=${encodeURIComponent(relativeFile)}`;
    }
    if (/^https?:\/\//i.test(url)) {
      try {
        const parsed = new URL(url);
        if (parsed.pathname.startsWith("/api/skills/")) {
          return toSameOriginSkillUrl(parsed.pathname, parsed.search);
        }
      } catch {
        return url;
      }
    }
    if (url.startsWith("/api/")) {
      return toSameOriginSkillUrl(url);
    }
    if (url.startsWith("/skills/")) {
      return toSameOriginSkillUrl(url);
    }
    return url;
  }, []);

  const downloadWithAuth = useCallback(async (url: string) => {
    const normalizedUrl = toApiDownloadUrl(url);
    const response = await fetch(normalizedUrl, {
      headers: {
        ...getAuthHeaders(),
      },
    });
    if (!response.ok) {
      throw new Error(`下载失败：${response.status}`);
    }
    const blob = await response.blob();
    const disposition = response.headers.get("content-disposition") || "";
    const filename = filenameFromDisposition(disposition)
      || filenameFromDownloadUrl(normalizedUrl)
      || "download";
    const objectUrl = URL.createObjectURL(blob);
    const anchor = document.createElement("a");
    anchor.href = objectUrl;
    anchor.download = filename;
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    URL.revokeObjectURL(objectUrl);
  }, [toApiDownloadUrl]);

  const filenameFromDisposition = (disposition: string) => {
    const starMatch = disposition.match(/filename\*=([^;]+)/i);
    if (starMatch?.[1]) {
      const value = starMatch[1].trim().replace(/^"|"$/g, "");
      const encoded = value.includes("''") ? value.substring(value.indexOf("''") + 2) : value;
      try {
        return decodeURIComponent(encoded);
      } catch {
        return encoded;
      }
    }
    const normalMatch = disposition.match(/(?:^|;\s*)filename=([^;]+)/i);
    if (!normalMatch?.[1]) {
      return "";
    }
    const value = normalMatch[1].trim().replace(/^"|"$/g, "");
    const mimeMatch = value.match(/^=\?UTF-8\?[BQ]\?(.+)\?=$/i);
    if (mimeMatch?.[1]) {
      try {
        return decodeURIComponent(mimeMatch[1].replace(/_/g, "%20").replace(/=([0-9A-F]{2})/gi, "%$1"));
      } catch {
        return value;
      }
    }
    return value;
  };

  const filenameFromDownloadUrl = (url: string) => {
    try {
      const parsed = new URL(url, window.location.origin);
      const path = parsed.searchParams.get("path");
      if (path) {
        return decodeURIComponent(path.split("/").pop() || "download");
      }
      return decodeURIComponent(parsed.pathname.split("/").pop() || "download");
    } catch {
      return "download";
    }
  };

  const handleContentClick = useCallback(
    async (event: React.MouseEvent<HTMLDivElement>) => {
      const target = event.target as HTMLElement | null;
      const anchor = target?.closest("a");
      const href = anchor?.getAttribute("href");
      if (!href || (!href.includes("/api/skills/") && !href.startsWith("artifact://"))) {
        return;
      }
      event.preventDefault();
      try {
        await downloadWithAuth(href);
      } catch (error) {
        console.error("Skill file download failed:", error);
        message.error(error instanceof Error ? error.message : "下载失败");
      }
    },
    [downloadWithAuth],
  );

  // 检查是否接近底部
  const checkIfNearBottom = useCallback(() => {
    const container = scrollContainerRef.current;
    if (!container) return false;

    const { scrollTop, clientHeight, scrollHeight } = container;
    const distanceFromBottom = scrollHeight - scrollTop - clientHeight;
    return distanceFromBottom <= SCROLL_THRESHOLD;
  }, []);

  // 滚动到底部
  const scrollToBottom = useCallback(() => {
    const container = scrollContainerRef.current;
    if (!container) return;

    // 使用 requestAnimationFrame 确保 DOM 更新完成后再滚动
    requestAnimationFrame(() => {
      if (container) {
        container.scrollTop = container.scrollHeight;
      }
    });
  }, []);

  // 处理滚动事件，实时更新是否接近底部的状态
  const handleScroll = useCallback(async () => {
    const container = scrollContainerRef.current;
    if (
      container
      && container.scrollTop <= 80
      && hasMore
      && !loadingMore
      && !loadMoreInFlightRef.current
      && onLoadMore
    ) {
      loadMoreInFlightRef.current = true;
      const previousHeight = container.scrollHeight;
      const previousTop = container.scrollTop;
      try {
        await onLoadMore();
        requestAnimationFrame(() => {
          const currentContainer = scrollContainerRef.current;
          if (currentContainer) {
            currentContainer.scrollTop =
              currentContainer.scrollHeight - previousHeight + previousTop;
          }
        });
      } finally {
        loadMoreInFlightRef.current = false;
      }
    }
    const nearBottom = checkIfNearBottom();
    setIsNearBottom(nearBottom);
  }, [checkIfNearBottom, hasMore, loadingMore, onLoadMore]);

  // 监听滚动事件
  useEffect(() => {
    const container = scrollContainerRef.current;
    if (!container) return;

    // 初始化时检查是否在底部（延迟执行以避免同步 setState）
    const initTimer = setTimeout(() => {
      setIsNearBottom(checkIfNearBottom());
    }, 0);

    container.addEventListener("scroll", handleScroll, { passive: true });

    return () => {
      clearTimeout(initTimer);
      container.removeEventListener("scroll", handleScroll);
    };
  }, [handleScroll, checkIfNearBottom]);

  // 监听消息变化，决定是否自动滚动
  useEffect(() => {
    const hasNewMessage = messages.length > prevMessagesLengthRef.current;
    prevMessagesLengthRef.current = messages.length;

    // 如果有新消息且用户接近底部，则自动滚动
    if (hasNewMessage && isNearBottom) {
      scrollToBottom();
    }
  }, [messages, isNearBottom, scrollToBottom]);

  // 当 displayAgentStatus 变化时，如果用户接近底部，也自动滚动
  useEffect(() => {
    if (displayAgentStatus && isNearBottom) {
      scrollToBottom();
    }
  }, [displayAgentStatus, isNearBottom, scrollToBottom]);

  useEffect(() => {
    if (scrollToBottomSignal > 0) {
      scrollToBottom();
      setIsNearBottom(true);
    }
  }, [scrollToBottomSignal, scrollToBottom]);

  // 获取状态标签
  const getStatusLabel = () => {
    switch (agentStatusType) {
      case "AI_PLANNING":
        return "规划中";
      case "AI_THINKING":
        return "思考中";
      case "AI_EXECUTING":
        return "执行中";
      case "AI_ERROR":
        return "执行失败";
      default:
        return "处理中";
    }
  };

  return (
    <div 
      ref={scrollContainerRef}
      className="flex-1 px-16 pt-4 overflow-y-scroll"
    >
      {(loadingMore || hasMore) && (
        <div className="pb-3 text-center text-xs text-gray-400">
          {loadingMore ? "正在加载更早消息..." : "向上滚动加载更早消息"}
        </div>
      )}
      {messages.map((message) => {
        return (
          <div className="mb-4" key={message.id}>
            {/* Assistant 消息 */}
            {message.role === "assistant" && (
              <Bubble
                content={
                  <div className="w-full">
                    {/* 工具调用展示 */}
                    {message.metadata?.toolCalls &&
                      message.metadata.toolCalls.length > 0 && (
                        <div className="mb-2 flex flex-wrap gap-2">
                          {message.metadata.toolCalls.map((toolCall) => (
                            <ToolCallDisplay key={toolCall.id} toolCall={toolCall} />
                          ))}
                        </div>
                      )}
                    {/* 消息内容 */}
                    {message.content && (
                      <div onClick={handleContentClick}>
                        <XMarkdown
                          streaming={{ enableAnimation: false, hasNextChunk: true }}
                        >
                          {message.content}
                        </XMarkdown>
                      </div>
                    )}
                  </div>
                }
                placement="start"
              />
            )}

            {/* Tool 消息 - 简洁展示，不使用气泡 */}
            {message.role === "tool" && message.metadata?.toolResponse && (
              <div className="flex justify-start">
                <div className="max-w-[85%]">
                  <ToolResponseDisplay toolResponse={message.metadata.toolResponse} />
                </div>
              </div>
            )}

            {/* User 消息 */}
            {message.role === "user" && (
              <Bubble content={message.content} placement="end" />
            )}

            {/* System 消息 */}
            {message.role === "system" && (
              <div className="flex justify-center">
                <div className="px-3 py-1 bg-gray-100 text-gray-600 text-xs rounded-full flex items-center gap-1">
                  <RobotOutlined />
                  <span>{message.content}</span>
                </div>
              </div>
            )}
          </div>
        );
      })}
      {displayAgentStatus && (
        <div className="mb-3">
          <div
            className="animate-pulse"
            style={{
              animation: "pulse 0.8s cubic-bezier(0.4, 0, 0.6, 1) infinite",
              filter: "brightness(1.15)",
            }}
          >
            <Bubble
              content={
                <span className="flex items-center gap-2">
                  <span
                    className="font-semibold text-blue-600"
                    style={{
                      animation:
                        "pulse 0.7s cubic-bezier(0.4, 0, 0.6, 1) infinite",
                      textShadow:
                        "0 0 10px rgba(37, 99, 235, 1), 0 0 20px rgba(37, 99, 235, 0.8), 0 0 30px rgba(37, 99, 235, 0.5)",
                      filter: "brightness(1.3)",
                    }}
                  >
                    ✨ {getStatusLabel()}
                  </span>
                  <span className="text-gray-400">·</span>
                  <span className="text-gray-600">{agentStatusText}</span>
                </span>
              }
              placement="start"
            />
          </div>
        </div>
      )}
    </div>
  );
};

export default AgentChatHistory;
