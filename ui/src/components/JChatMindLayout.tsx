import { Routes, Route } from "react-router-dom";
import Layout from "../layout/Layout.tsx";
import Sidebar from "../layout/Sidebar.tsx";
import SideMenu from "./SideMenu.tsx";
import Content from "../layout/Content.tsx";
import AgentChatView from "./views/AgentChatView.tsx";
import KnowledgeBaseView from "./views/KnowledgeBaseView.tsx";
import SkillView from "./views/SkillView.tsx";

interface JChatMindLayoutProps {
  currentUserEmail: string;
  onLogout: () => Promise<void>;
}

export default function JChatMindLayout({
  currentUserEmail,
  onLogout,
}: JChatMindLayoutProps) {
  return (
    <Layout>
      <Sidebar>
        <SideMenu currentUserEmail={currentUserEmail} onLogout={onLogout} />
      </Sidebar>
      <Content>
        <Routes>
          <Route path="/" element={<AgentChatView />} />
          <Route path="/agent" element={<AgentChatView />} />
          <Route path="/chat" element={<AgentChatView />} />
          <Route path="/chat/:chatSessionId" element={<AgentChatView />} />
          <Route path="/knowledge-base" element={<KnowledgeBaseView />} />
          <Route
            path="/knowledge-base/:knowledgeBaseId"
            element={<KnowledgeBaseView />}
          />
          <Route path="/skills" element={<SkillView />} />
        </Routes>
      </Content>
    </Layout>
  );
}
