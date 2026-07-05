import { useCallback, useEffect, useState } from "react";
import { message } from "antd";
import {
  deleteSkill,
  getSkills,
  type SkillVO,
  uploadSkill,
} from "../api/api.ts";

const SKILLS_CHANGED_EVENT = "jchatmind:skills-changed";
const AGENTS_CHANGED_EVENT = "jchatmind:agents-changed";

export function useSkills() {
  const [skills, setSkills] = useState<SkillVO[]>([]);
  const [loading, setLoading] = useState(false);

  const refreshSkills = useCallback(async () => {
    setLoading(true);
    try {
      const response = await getSkills();
      setSkills(response.skills);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    refreshSkills();
    const handleSkillsChanged = () => {
      refreshSkills();
    };
    window.addEventListener(SKILLS_CHANGED_EVENT, handleSkillsChanged);
    return () => {
      window.removeEventListener(SKILLS_CHANGED_EVENT, handleSkillsChanged);
    };
  }, [refreshSkills]);

  useEffect(() => {
    const hasIndexingSkill = skills.some((skill) => skill.status === "INDEXING");
    if (!hasIndexingSkill) {
      return;
    }
    const timer = window.setInterval(() => {
      refreshSkills();
    }, 2000);
    return () => window.clearInterval(timer);
  }, [skills, refreshSkills]);

  async function uploadSkillHandle(file: File) {
    await uploadSkill(file);
    await refreshSkills();
    window.dispatchEvent(new Event(SKILLS_CHANGED_EVENT));
    message.success("Skill 已接收，知识源正在索引");
  }

  async function deleteSkillHandle(skillId: string) {
    await deleteSkill(skillId);
    await refreshSkills();
    window.dispatchEvent(new Event(SKILLS_CHANGED_EVENT));
    window.dispatchEvent(new Event(AGENTS_CHANGED_EVENT));
    message.success("Skill 已删除");
  }

  return {
    skills,
    loading,
    refreshSkills,
    uploadSkillHandle,
    deleteSkillHandle,
  };
}
