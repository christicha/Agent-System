import { useEffect, useState } from "react";
import { message } from "antd";
import {
  type AgentVO,
  createAgent,
  type CreateAgentRequest,
  getAgents,
  deleteAgent,
  updateAgent,
  type UpdateAgentRequest,
} from "../api/api.ts";

const AGENTS_CHANGED_EVENT = "jchatmind:agents-changed";
const CHAT_SESSIONS_CHANGED_EVENT = "jchatmind:chat-sessions-changed";

export function useAgents() {
  const [agents, setAgents] = useState<AgentVO[]>([]);

  useEffect(() => {
    async function fetchData() {
      const resp = await getAgents();
      setAgents(resp.agents);
    }

    fetchData().then();

    const handleAgentsChanged = () => {
      fetchData().then();
    };
    window.addEventListener(AGENTS_CHANGED_EVENT, handleAgentsChanged);
    return () => {
      window.removeEventListener(AGENTS_CHANGED_EVENT, handleAgentsChanged);
    };
  }, []);

  async function refreshAgents() {
    const resp = await getAgents();
    setAgents(resp.agents);
  }

  async function createAgentHandle(agent: CreateAgentRequest) {
    try {
      await createAgent(agent);
      await refreshAgents();
      window.dispatchEvent(new Event(AGENTS_CHANGED_EVENT));
      message.success("Agent created");
    } catch (error) {
      console.error("Failed to create agent:", error);
      message.error(error instanceof Error ? error.message : "Failed to create agent");
      throw error;
    }
  }

  async function deleteAgentHandle(agentId: string) {
    await deleteAgent(agentId);
    await refreshAgents();
    window.dispatchEvent(new Event(AGENTS_CHANGED_EVENT));
    window.dispatchEvent(new Event(CHAT_SESSIONS_CHANGED_EVENT));
  }

  async function updateAgentHandle(
    agentId: string,
    request: UpdateAgentRequest,
  ) {
    await updateAgent(agentId, request);
    await refreshAgents();
    window.dispatchEvent(new Event(AGENTS_CHANGED_EVENT));
  }

  return {
    agents,
    createAgentHandle,
    deleteAgentHandle,
    updateAgentHandle,
    refreshAgents,
  };
}
