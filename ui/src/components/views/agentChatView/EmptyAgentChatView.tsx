import React, { useEffect, useMemo, useState } from "react";
import { BulbOutlined, DownOutlined, MessageOutlined, RobotOutlined } from "@ant-design/icons";
import { Sender } from "@ant-design/x";
import { Card, Select, Space, Typography, message as antdMessage } from "antd";
import { useNavigate } from "react-router-dom";
import { type AgentVO, createChatSession } from "../../../api/api.ts";
import { useChatSessions } from "../../../hooks/useChatSessions.ts";
import { getAgentEmoji } from "../../../utils";

const { Title, Text } = Typography;

interface EmptyAgentChatViewProps {
  loading: boolean;
  agents: AgentVO[];
  initialAgentId?: string;
}

const EmptyAgentChatView: React.FC<EmptyAgentChatViewProps> = ({ loading, agents, initialAgentId }) => {
  const [message, setMessage] = useState("");
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(initialAgentId || null);
  const [submitting, setSubmitting] = useState(false);
  const navigate = useNavigate();
  const { refreshChatSessions } = useChatSessions();

  const agentsWithEmoji = useMemo(
    () =>
      agents.map((agent) => ({
        ...agent,
        emoji: getAgentEmoji(agent.id),
      })),
    [agents],
  );

  useEffect(() => {
    if (initialAgentId) {
      setSelectedAgentId(initialAgentId);
    }
  }, [initialAgentId]);

  const effectiveAgentId = selectedAgentId || initialAgentId || agents[0]?.id || null;

  async function handleSubmit() {
    const trimmedMessage = message.trim();
    if (!trimmedMessage) {
      return;
    }
    if (!effectiveAgentId) {
      antdMessage.warning("请先创建一个智能体");
      return;
    }

    try {
      setSubmitting(true);
      const response = await createChatSession({
        agentId: effectiveAgentId,
        title: trimmedMessage.slice(0, 20),
      });
      await refreshChatSessions();
      setMessage("");
      navigate(`/chat/${response.chatSessionId}`, {
        state: {
          init: true,
          initMessage: trimmedMessage,
          agentId: effectiveAgentId,
        },
      });
    } catch (error) {
      console.error("Failed to create chat session:", error);
      antdMessage.error("创建会话失败，请稍后重试");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="flex flex-col h-full">
      {agents.length > 0 && (
        <div className="border-b border-gray-200 bg-white px-4 py-3">
          <Select
            value={effectiveAgentId}
            onChange={(value) => setSelectedAgentId(value)}
            style={{ width: 220 }}
            suffixIcon={<DownOutlined className="text-gray-400" />}
            placeholder="选择智能体"
            optionRender={(option) => (
              <div className="flex items-center gap-2">
                <span className="text-lg">
                  {agentsWithEmoji.find((agent) => agent.id === option.value)?.emoji}
                </span>
                <span className="text-sm">{option.label}</span>
              </div>
            )}
            options={agentsWithEmoji.map((agent) => ({
              value: agent.id,
              label: agent.name,
            }))}
          />
        </div>
      )}

      <div className="flex-1 flex items-center justify-center p-6">
        <div className="max-w-2xl w-full space-y-6">
          <div className="text-center mb-8">
            <Title level={2} className="mb-2">
              开始新的对话
            </Title>
            <Text type="secondary" className="text-base">
              选择一个智能体，然后在下方输入消息开始聊天
            </Text>
          </div>

          <Space orientation="vertical" size="large" className="w-full">
            <FeatureCard
              icon={<RobotOutlined className="text-white text-xl" />}
              title="智能对话"
              description="与 AI 助手进行智能对话，获取帮助和建议"
              gradient="from-blue-400 to-purple-400"
            />
            <FeatureCard
              icon={<BulbOutlined className="text-white text-xl" />}
              title="知识问答"
              description="基于知识库进行问答，获取更准确的信息"
              gradient="from-green-400 to-teal-400"
            />
            <FeatureCard
              icon={<MessageOutlined className="text-white text-xl" />}
              title="快速开始"
              description="直接输入消息，立即创建新会话"
              gradient="from-orange-400 to-red-400"
            />
          </Space>
        </div>
      </div>

      <div className="border-t border-gray-200 bg-white px-4 py-4">
        <Sender
          onSubmit={handleSubmit}
          value={message}
          loading={loading || submitting}
          placeholder="输入消息开始对话..."
          onChange={setMessage}
        />
      </div>
    </div>
  );
};

function FeatureCard({
  icon,
  title,
  description,
  gradient,
}: {
  icon: React.ReactNode;
  title: string;
  description: string;
  gradient: string;
}) {
  return (
    <Card hoverable className="cursor-pointer transition-all hover:shadow-lg">
      <Space size="middle">
        <div className={`w-12 h-12 rounded-full bg-gradient-to-br ${gradient} flex items-center justify-center`}>
          {icon}
        </div>
        <div>
          <Title level={5} className="mb-1">
            {title}
          </Title>
          <Text type="secondary">{description}</Text>
        </div>
      </Space>
    </Card>
  );
}

export default EmptyAgentChatView;
