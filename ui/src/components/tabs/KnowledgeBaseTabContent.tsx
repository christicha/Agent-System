import React, { useMemo } from "react";
import { BookOutlined, DeleteOutlined, MoreOutlined, PlusOutlined } from "@ant-design/icons";
import { Button, Divider, Dropdown, Modal } from "antd";
import type { MenuProps } from "antd";
import type { KnowledgeBase } from "../../types";
import { getKnowledgeBaseEmoji } from "../../utils";

interface KnowledgeBaseTabContentProps {
  knowledgeBases: KnowledgeBase[];
  onCreateKnowledgeBaseClick?: () => void;
  onSelectKnowledgeBase?: (knowledgeBaseId: string) => void;
  onDeleteKnowledgeBase?: (knowledgeBaseId: string) => Promise<void>;
}

const KnowledgeBaseTabContent: React.FC<KnowledgeBaseTabContentProps> = ({
  knowledgeBases,
  onCreateKnowledgeBaseClick,
  onSelectKnowledgeBase,
  onDeleteKnowledgeBase,
}) => {
  const knowledgeBasesWithEmoji = useMemo(
    () =>
      knowledgeBases.map((knowledgeBase) => ({
        ...knowledgeBase,
        emoji: getKnowledgeBaseEmoji(knowledgeBase.knowledgeBaseId),
      })),
    [knowledgeBases],
  );

  function getMenuItems(knowledgeBase: KnowledgeBase): MenuProps["items"] {
    if (!onDeleteKnowledgeBase) {
      return [];
    }
    return [
      {
        key: "delete",
        label: "删除",
        icon: <DeleteOutlined />,
        danger: true,
        onClick: ({ domEvent }) => {
          domEvent.stopPropagation();
          Modal.confirm({
            title: "删除知识库？",
            content: `知识库“${knowledgeBase.name}”及其文档和切片将被删除，此操作无法撤销。`,
            okText: "删除",
            cancelText: "取消",
            okType: "danger",
            onOk: () => onDeleteKnowledgeBase(knowledgeBase.knowledgeBaseId),
          });
        },
      },
    ];
  }

  return (
    <div className="flex flex-col h-full">
      <Button
        color="geekblue"
        variant="filled"
        icon={<PlusOutlined />}
        onClick={onCreateKnowledgeBaseClick}
        className="w-full"
      >
        新建知识库
      </Button>
      <Divider />

      <div className="flex-1 overflow-y-auto rounded-lg">
        {knowledgeBases.length === 0 ? (
          <div className="flex flex-col items-center justify-center h-full text-gray-400">
            <BookOutlined className="text-4xl mb-2" />
            <p className="text-sm">暂无知识库</p>
            <p className="text-xs mt-1">点击上方按钮创建</p>
          </div>
        ) : (
          <div className="space-y-1.5 p-1.5">
            {knowledgeBasesWithEmoji.map((knowledgeBase) => (
              <div
                key={knowledgeBase.knowledgeBaseId}
                onClick={() => onSelectKnowledgeBase?.(knowledgeBase.knowledgeBaseId)}
                className="w-full px-3 py-2.5 rounded-md bg-white cursor-pointer transition hover:bg-gray-100 hover:shadow-sm group"
              >
                <div className="flex items-start gap-3">
                  <div className="w-8 h-8 rounded-md bg-blue-100 flex items-center justify-center shrink-0 text-lg mt-0.5">
                    {knowledgeBase.emoji}
                  </div>
                  <div className="flex-1 min-w-0">
                    <div className="font-medium text-gray-900 truncate">{knowledgeBase.name}</div>
                    {knowledgeBase.description && (
                      <div className="text-xs text-gray-500 mt-1 line-clamp-2">
                        {knowledgeBase.description}
                      </div>
                    )}
                  </div>
                  {onDeleteKnowledgeBase && (
                    <div
                      onClick={(event) => event.stopPropagation()}
                      className="opacity-0 group-hover:opacity-100 transition-opacity shrink-0"
                    >
                      <Dropdown
                        menu={{ items: getMenuItems(knowledgeBase) }}
                        trigger={["click"]}
                        placement="bottomRight"
                      >
                        <Button
                          type="text"
                          size="small"
                          icon={<MoreOutlined />}
                          aria-label={`管理知识库 ${knowledgeBase.name}`}
                        />
                      </Dropdown>
                    </div>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
};

export default KnowledgeBaseTabContent;
