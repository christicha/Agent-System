import { useCallback, useEffect, useState } from "react";
import {
  createKnowledgeBase,
  deleteKnowledgeBase,
  getKnowledgeBases,
  type CreateKnowledgeBaseRequest,
} from "../api/api.ts";
import type { KnowledgeBase } from "../types";

const KNOWLEDGE_BASES_CHANGED_EVENT = "jchatmind:knowledge-bases-changed";

export function useKnowledgeBases() {
  const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBase[]>([]);

  const refreshKnowledgeBases = useCallback(async () => {
    const response = await getKnowledgeBases();
    setKnowledgeBases(
      response.knowledgeBases.map((knowledgeBase) => ({
        knowledgeBaseId: knowledgeBase.id,
        name: knowledgeBase.name,
        description: knowledgeBase.description || "",
      })),
    );
  }, []);

  useEffect(() => {
    refreshKnowledgeBases();
    const handleChanged = () => {
      refreshKnowledgeBases();
    };
    window.addEventListener(KNOWLEDGE_BASES_CHANGED_EVENT, handleChanged);
    return () => {
      window.removeEventListener(KNOWLEDGE_BASES_CHANGED_EVENT, handleChanged);
    };
  }, [refreshKnowledgeBases]);

  async function createKnowledgeBaseHandle(request: CreateKnowledgeBaseRequest) {
    await createKnowledgeBase(request);
    await refreshKnowledgeBases();
    window.dispatchEvent(new Event(KNOWLEDGE_BASES_CHANGED_EVENT));
  }

  async function deleteKnowledgeBaseHandle(knowledgeBaseId: string) {
    await deleteKnowledgeBase(knowledgeBaseId);
    await refreshKnowledgeBases();
    window.dispatchEvent(new Event(KNOWLEDGE_BASES_CHANGED_EVENT));
  }

  return {
    knowledgeBases,
    createKnowledgeBaseHandle,
    deleteKnowledgeBaseHandle,
    refreshKnowledgeBases,
  };
}
