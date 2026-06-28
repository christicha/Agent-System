import React, { useCallback, useEffect, useState } from "react";
import { Button, Checkbox, Empty, Input, Modal, Select, Slider, Spin, message } from "antd";
import TextArea from "antd/es/input/TextArea";
import { ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import {
  type AgentVO,
  type ChatModelVO,
  type CreateAgentRequest,
  type ModelType,
  type SkillVO,
  type ToolVO,
  type UpdateAgentRequest,
  getModels,
  getOptionalTools,
  getSkills,
  reloadModels,
} from "../../api/api.ts";
import { useKnowledgeBases } from "../../hooks/useKnowledgeBases.ts";

interface AddAgentModalProps {
  open: boolean;
  onClose: () => void;
  createAgentHandle: (request: CreateAgentRequest) => Promise<void>;
  updateAgentHandle?: (agentId: string, request: UpdateAgentRequest) => Promise<void>;
  editingAgent?: AgentVO | null;
}

const menuItems = [
  { key: "base", label: "基础设置" },
  { key: "model", label: "模型设置" },
  { key: "knowledge", label: "知识库设置" },
  { key: "tools", label: "工具调用" },
  { key: "skills", label: "Skill" },
];

const defaultFormData: CreateAgentRequest = {
  name: "智能体助手",
  description: "",
  systemPrompt: "你是一个很有用的智能体助手",
  model: "",
  allowedTools: [],
  allowedKbs: [],
  allowedSkills: [],
  chatOptions: {
    temperature: 0.7,
    topP: 1.0,
    messageLength: 10,
  },
};

const AddAgentModal: React.FC<AddAgentModalProps> = ({
  open,
  onClose,
  createAgentHandle,
  updateAgentHandle,
  editingAgent,
}) => {
  const [selectedKey, setSelectedKey] = useState("base");
  const { knowledgeBases } = useKnowledgeBases();
  const [tools, setTools] = useState<ToolVO[]>([]);
  const [skills, setSkills] = useState<SkillVO[]>([]);
  const [models, setModels] = useState<ChatModelVO[]>([]);
  const [modelsLoading, setModelsLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [formData, setFormData] = useState<CreateAgentRequest>(defaultFormData);

  const isEditMode = !!editingAgent;

  const fetchModels = useCallback(async (reload = false) => {
    try {
      setModelsLoading(true);
      const resp = reload ? await reloadModels() : await getModels();
      setModels(resp.models);
      setFormData((current) => {
        if (current.model && resp.models.some((model) => model.id === current.model)) {
          return current;
        }
        return {
          ...current,
          model: resp.models[0]?.id || "",
        };
      });
      if (reload) {
        message.success("模型注册表已刷新");
      }
    } catch (error) {
      console.error(reload ? "Failed to reload registered models:" : "Failed to fetch registered models:", error);
      message.error(reload ? "刷新模型注册表失败" : "获取模型注册表失败");
    } finally {
      setModelsLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!open) {
      return;
    }
    if (editingAgent) {
      setFormData({
        name: editingAgent.name,
        description: editingAgent.description || "",
        systemPrompt: editingAgent.systemPrompt || "",
        model: editingAgent.model,
        allowedTools: editingAgent.allowedTools || [],
        allowedKbs: editingAgent.allowedKbs || [],
        allowedSkills: editingAgent.allowedSkills || [],
        chatOptions: editingAgent.chatOptions || defaultFormData.chatOptions,
      });
    } else {
      setFormData(defaultFormData);
    }
    setSelectedKey("base");
  }, [editingAgent, open]);

  useEffect(() => {
    if (!open) {
      return;
    }

    async function fetchTools() {
      try {
        const resp = await getOptionalTools();
        setTools(resp.tools);
      } catch (error) {
        console.error("Failed to fetch tools:", error);
      }
    }

    async function fetchSkills() {
      try {
        const resp = await getSkills();
        setSkills(resp.skills);
      } catch (error) {
        console.error("Failed to fetch skills:", error);
      }
    }

    async function fetchModelsOnOpen() {
      try {
        setModelsLoading(true);
        const resp = await getModels();
        setModels(resp.models);
        setFormData((current) => {
          if (current.model && resp.models.some((model) => model.id === current.model)) {
            return current;
          }
          return {
            ...current,
            model: resp.models[0]?.id || "",
          };
        });
      } catch (error) {
        console.error("Failed to fetch registered models:", error);
        message.error("获取模型注册表失败");
      } finally {
        setModelsLoading(false);
      }
    }

    fetchTools();
    fetchSkills();
    fetchModelsOnOpen();
  }, [open]);

  async function handleSave() {
    if (!formData.name?.trim()) {
      message.warning("请输入智能体名称");
      setSelectedKey("base");
      return;
    }
    if (!formData.model) {
      message.warning("请选择模型");
      setSelectedKey("model");
      return;
    }

    try {
      setSaving(true);
      if (isEditMode && editingAgent && updateAgentHandle) {
        await updateAgentHandle(editingAgent.id, formData);
      } else {
        await createAgentHandle(formData);
      }
      onClose();
    } finally {
      setSaving(false);
    }
  }

  return (
    <Modal
      open={open}
      onCancel={onClose}
      title={isEditMode ? "编辑智能体" : "新建智能体"}
      footer={null}
      width={820}
      centered
    >
      <div className="flex h-[520px]">
        <div className="w-[150px] h-full border-r border-gray-200 pr-2">
          <div className="flex flex-col gap-1 select-none">
            {menuItems.map((item) => {
              const selected = selectedKey === item.key;
              return (
                <button
                  key={item.key}
                  type="button"
                  onClick={() => setSelectedKey(item.key)}
                  className={`text-left px-3 py-2 rounded-md transition ${
                    selected ? "bg-gray-100 text-gray-950 font-medium" : "text-gray-600 hover:bg-gray-50"
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </div>
        </div>

        <div className="flex-1 h-full relative">
          <div className="px-5 pb-16 h-full overflow-y-auto">
            {selectedKey === "base" && (
              <div className="space-y-4">
                <FieldLabel title="名称" />
                <Input
                  placeholder="请输入智能体名称"
                  value={formData.name}
                  onChange={(e) => setFormData({ ...formData, name: e.target.value })}
                />

                <FieldLabel title="描述" />
                <TextArea
                  placeholder="请输入智能体描述"
                  rows={2}
                  value={formData.description}
                  onChange={(e) => setFormData({ ...formData, description: e.target.value })}
                />

                <FieldLabel title="系统提示词" />
                <TextArea
                  placeholder="请输入系统提示词"
                  rows={10}
                  value={formData.systemPrompt}
                  onChange={(e) => setFormData({ ...formData, systemPrompt: e.target.value })}
                />
              </div>
            )}

            {selectedKey === "model" && (
              <div className="space-y-5">
                <div>
                  <FieldLabel title="选择模型" />
                  <Select
                    showSearch
                    loading={modelsLoading}
                    options={models.map((model) => ({
                      value: model.id,
                      label: `${model.label || model.id} (${model.provider}/${model.model})`,
                    }))}
                    notFoundContent={modelsLoading ? <Spin size="small" /> : "暂无注册模型"}
                    placeholder="从 /api/models 注册表选择模型"
                    style={{ width: 360 }}
                    value={formData.model || undefined}
                    onChange={(value: ModelType) => setFormData({ ...formData, model: value })}
                  />
                  <Button
                    className="ml-2"
                    icon={<ReloadOutlined />}
                    loading={modelsLoading}
                    onClick={() => fetchModels(true)}
                  >
                    刷新注册表
                  </Button>
                </div>

                <SliderField
                  title="Temperature"
                  hint="0.0 - 2.0"
                  min={0}
                  max={2}
                  step={0.1}
                  value={formData.chatOptions?.temperature ?? 0.7}
                  onChange={(value) =>
                    setFormData({
                      ...formData,
                      chatOptions: { ...formData.chatOptions, temperature: value },
                    })
                  }
                />

                <SliderField
                  title="Top P"
                  hint="0.0 - 1.0"
                  min={0}
                  max={1}
                  step={0.1}
                  value={formData.chatOptions?.topP ?? 1}
                  onChange={(value) =>
                    setFormData({
                      ...formData,
                      chatOptions: { ...formData.chatOptions, topP: value },
                    })
                  }
                />

                <SliderField
                  title="消息窗口长度"
                  hint="1 - 100"
                  min={1}
                  max={100}
                  step={1}
                  value={formData.chatOptions?.messageLength ?? 10}
                  onChange={(value) =>
                    setFormData({
                      ...formData,
                      chatOptions: { ...formData.chatOptions, messageLength: value },
                    })
                  }
                />
              </div>
            )}

            {selectedKey === "knowledge" && (
              <SelectableList
                emptyText="暂无知识库，请先创建知识库"
                items={knowledgeBases.map((kb) => ({
                  id: kb.knowledgeBaseId,
                  title: kb.name,
                  description: kb.description,
                }))}
                selectedIds={formData.allowedKbs || []}
                onChange={(allowedKbs) => setFormData({ ...formData, allowedKbs })}
              />
            )}

            {selectedKey === "skills" && (
              <SelectableList
                emptyText="暂无 Skill，请先上传 Skill"
                items={skills.map((skill) => ({
                  id: skill.id,
                  title: skill.name,
                  description: `${skill.description || ""} 知识源: ${skill.knowledgeBaseId}`,
                }))}
                selectedIds={formData.allowedSkills || []}
                onChange={(allowedSkills) => setFormData({ ...formData, allowedSkills })}
              />
            )}

            {selectedKey === "tools" && (
              <SelectableList
                emptyText="暂无可用工具"
                items={tools.map((tool) => ({
                  id: tool.name,
                  title: tool.name,
                  description: tool.description,
                }))}
                selectedIds={formData.allowedTools || []}
                onChange={(allowedTools) => setFormData({ ...formData, allowedTools })}
              />
            )}
          </div>

          <div className="absolute bottom-0 right-0 bg-white pt-3">
            <Button
              type="primary"
              icon={<SaveOutlined />}
              loading={saving}
              disabled={!formData.model}
              onClick={handleSave}
            >
              {isEditMode ? "更新" : "保存"}
            </Button>
          </div>
        </div>
      </div>
    </Modal>
  );
};

function FieldLabel({ title }: { title: string }) {
  return <label className="block text-gray-700 font-medium mb-1">{title}</label>;
}

function SliderField({
  title,
  hint,
  min,
  max,
  step,
  value,
  onChange,
}: {
  title: string;
  hint: string;
  min: number;
  max: number;
  step: number;
  value: number;
  onChange: (value: number) => void;
}) {
  return (
    <div>
      <div className="flex items-center justify-between mb-2">
        <span className="text-sm text-gray-600">
          {title} <span className="text-gray-400 text-xs">({hint})</span>
        </span>
        <span className="text-sm font-medium text-gray-700 min-w-[48px] text-right">{value}</span>
      </div>
      <Slider min={min} max={max} step={step} value={value} onChange={onChange} />
    </div>
  );
}

function SelectableList({
  emptyText,
  items,
  selectedIds,
  onChange,
}: {
  emptyText: string;
  items: Array<{ id: string; title: string; description?: string }>;
  selectedIds: string[];
  onChange: (selectedIds: string[]) => void;
}) {
  if (items.length === 0) {
    return <Empty description={emptyText} />;
  }

  return (
    <div className="space-y-3">
      {items.map((item) => {
        const selected = selectedIds.includes(item.id);
        const nextSelectedIds = selected
          ? selectedIds.filter((id) => id !== item.id)
          : [...selectedIds, item.id];
        return (
          <div
            key={item.id}
            className={`border rounded-md p-4 cursor-pointer transition ${
              selected ? "border-blue-500 bg-blue-50" : "border-gray-200 hover:border-blue-400"
            }`}
            onClick={() => onChange(nextSelectedIds)}
          >
            <div className="flex items-start gap-3">
              <Checkbox
                checked={selected}
                onClick={(event) => event.stopPropagation()}
                onChange={() => onChange(nextSelectedIds)}
              />
              <div>
                <div className="font-medium text-gray-900">{item.title}</div>
                {item.description && <p className="text-sm text-gray-600 mt-1">{item.description}</p>}
              </div>
            </div>
          </div>
        );
      })}
    </div>
  );
}

export default AddAgentModal;
