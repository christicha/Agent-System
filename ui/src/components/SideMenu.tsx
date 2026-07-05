import React, { useState } from "react";
import { LogoutOutlined, RobotOutlined, UserOutlined } from "@ant-design/icons";
import { Button, Tabs, Tooltip, type TabsProps } from "antd";
import { useLocation, useNavigate } from "react-router-dom";
import AgentTabContent from "./tabs/AgentTabContent.tsx";
import AddAgentModal from "./modals/AddAgentModal.tsx";
import ChatTabContent from "./tabs/ChatTabContent.tsx";
import KnowledgeBaseTabContent from "./tabs/KnowledgeBaseTabContent.tsx";
import AddKnowledgeBaseModal from "./modals/AddKnowledgeBaseModal.tsx";
import { useAgents } from "../hooks/useAgents.ts";
import { useKnowledgeBases } from "../hooks/useKnowledgeBases.ts";

interface SideMenuProps {
  currentUserEmail: string;
  onLogout: () => Promise<void>;
}

const SideMenu: React.FC<SideMenuProps> = ({ currentUserEmail, onLogout }) => {
  const navigate = useNavigate();
  const location = useLocation();
  const [loggingOut, setLoggingOut] = useState(false);

  const [isAddAgentModalOpen, setIsAddAgentModalOpen] = useState(false);
  const toggleAddAgentModal = () => {
    setIsAddAgentModalOpen(!isAddAgentModalOpen);
    setEditingAgent(null);
  };

  const [editingAgent, setEditingAgent] = useState<
    import("../api/api.ts").AgentVO | null
  >(null);

  /**
   * 添加知识库模态框状态
   */
  const [isAddKnowledgeBaseModalOpen, setIsAddKnowledgeBaseModalOpen] =
    useState(false);
  const toggleAddKnowledgeBaseModal = () => {
    setIsAddKnowledgeBaseModalOpen(!isAddKnowledgeBaseModalOpen);
  };
  const { agents, createAgentHandle, deleteAgentHandle, updateAgentHandle } =
    useAgents();

  const [activeKey, setActiveKey] = useState(() => {
    if (location.pathname.startsWith("/agent")) return "agent";
    if (location.pathname.startsWith("/knowledge-base")) return "knowledgeBase";
    if (location.pathname.startsWith("/skills")) return "skills";
    if (location.pathname.startsWith("/chat")) return "chat";
    return "agent";
  });

  const {
    knowledgeBases,
    createKnowledgeBaseHandle,
    deleteKnowledgeBaseHandle,
  } = useKnowledgeBases();

  const handleDeleteAgent = async (agentId: string) => {
    await deleteAgentHandle(agentId);
    if (location.pathname.startsWith("/chat")) {
      navigate("/chat", { replace: true });
    }
    setActiveKey("chat");
  };

  // 处理标签页切换
  const handleTabChange = (key: string) => {
    setActiveKey(key);
  };

  const items: TabsProps["items"] = [
    {
      key: "agent",
      label: <span className="select-none">智能体助手</span>,
      children: (
        <AgentTabContent
          agents={agents}
          onSelectAgent={(agentId) => {
            setActiveKey("chat");
            navigate("/", {
              state: {
                agentId,
              },
            });
          }}
          onCreateAgentClick={toggleAddAgentModal}
          onEditAgent={(agent) => {
            setEditingAgent(agent);
            setIsAddAgentModalOpen(true);
          }}
          onDeleteAgent={handleDeleteAgent}
        />
      ),
    },
    {
      key: "chat",
      label: <span className="select-none">聊天记录</span>,
      children: <ChatTabContent />,
    },
    {
      key: "knowledgeBase",
      label: <span className="select-none">知识库</span>,
      children: (
        <KnowledgeBaseTabContent
          knowledgeBases={knowledgeBases}
          onCreateKnowledgeBaseClick={toggleAddKnowledgeBaseModal}
          onSelectKnowledgeBase={(knowledgeBaseId) => {
            navigate(`/knowledge-base/${knowledgeBaseId}`);
          }}
          onDeleteKnowledgeBase={deleteKnowledgeBaseHandle}
        />
      ),
    },
    {
      key: "skills",
      label: <span className="select-none">Skills</span>,
      children: (
        <div className="p-3">
          <Button type="primary" block onClick={() => navigate("/skills")}>
            管理 Skill
          </Button>
        </div>
      ),
    },
  ];

  return (
    <div className="px-4 flex flex-col h-full">
      <div className="h-14 w-full flex items-center border-b border-gray-200">
        <div className="flex items-center gap-2.5 mx-4">
          <RobotOutlined className="text-xl text-indigo-600" />
          <div className="text-lg font-semibold select-none text-gray-900">
            JChatMind
          </div>
        </div>
      </div>
      <div className="flex-1 min-h-0 flex flex-col">
        <Tabs
          activeKey={activeKey}
          onChange={handleTabChange}
          items={items}
          // className="h-full flex flex-col [&_.ant-tabs-content-holder]:flex-1 [&_.ant-tabs-content-holder]:min-h-0 [&_.ant-tabs-content]:h-full [&_.ant-tabs-tabpane]:h-full"
        />
      </div>
      <div className="border-t border-gray-200 py-3 px-2 flex items-center gap-2">
        <div className="w-8 h-8 rounded-full bg-gray-100 flex items-center justify-center shrink-0">
          <UserOutlined className="text-gray-600" />
        </div>
        <div className="flex-1 min-w-0">
          <div className="text-xs text-gray-500">当前用户</div>
          <div className="text-sm text-gray-800 truncate" title={currentUserEmail}>
            {currentUserEmail || "加载中..."}
          </div>
        </div>
        <Tooltip title="退出登录">
          <Button
            type="text"
            icon={<LogoutOutlined />}
            aria-label="退出登录"
            loading={loggingOut}
            onClick={async () => {
              setLoggingOut(true);
              try {
                await onLogout();
              } finally {
                setLoggingOut(false);
              }
            }}
          />
        </Tooltip>
      </div>
      <AddAgentModal
        open={isAddAgentModalOpen}
        onClose={toggleAddAgentModal}
        createAgentHandle={createAgentHandle}
        updateAgentHandle={updateAgentHandle}
        editingAgent={editingAgent}
      />
      <AddKnowledgeBaseModal
        open={isAddKnowledgeBaseModalOpen}
        onClose={toggleAddKnowledgeBaseModal}
        createKnowledgeBaseHandle={createKnowledgeBaseHandle}
      />
    </div>
  );
};

export default SideMenu;
