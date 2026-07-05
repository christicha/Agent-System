import React, { useState } from "react";
import {
  Button,
  Card,
  Empty,
  Popconfirm,
  Progress,
  Table,
  Tag,
  Typography,
  Upload,
  message,
  type UploadProps,
} from "antd";
import {
  DeleteOutlined,
  FileZipOutlined,
  UploadOutlined,
} from "@ant-design/icons";
import { useSkills } from "../../hooks/useSkills.ts";
import type { SkillVO } from "../../api/api.ts";

const { Title, Text, Paragraph } = Typography;

const statusText: Record<string, string> = {
  INDEXING: "索引中",
  READY: "已就绪",
  PARTIAL_READY: "部分就绪",
  FAILED: "索引失败",
};

const statusColor: Record<string, string> = {
  INDEXING: "processing",
  READY: "success",
  PARTIAL_READY: "warning",
  FAILED: "error",
};

const SkillView: React.FC = () => {
  const { skills, loading, uploadSkillHandle, deleteSkillHandle } = useSkills();
  const [uploading, setUploading] = useState(false);

  const handleUpload: UploadProps["customRequest"] = async (options) => {
    const { file, onSuccess, onError } = options;
    setUploading(true);
    try {
      await uploadSkillHandle(file as File);
      onSuccess?.(file);
    } catch (error) {
      message.error(error instanceof Error ? error.message : "Skill 上传失败");
      onError?.(error as Error);
    } finally {
      setUploading(false);
    }
  };

  const columns = [
    {
      title: "Skill",
      dataIndex: "name",
      key: "name",
      render: (text: string, record: SkillVO) => (
        <div>
          <div className="font-medium text-gray-900">{text}</div>
          {record.description && (
            <div className="mt-1 text-sm text-gray-500">{record.description}</div>
          )}
          {record.whenToUse && (
            <div className="mt-1 text-xs text-gray-400">适用场景：{record.whenToUse}</div>
          )}
        </div>
      ),
    },
    {
      title: "知识源",
      dataIndex: "knowledgeBaseId",
      key: "knowledgeBaseId",
      width: 260,
      render: (knowledgeBaseId: string) => (
        <Text code copyable>
          {knowledgeBaseId}
        </Text>
      ),
    },
    {
      title: "接收状态",
      dataIndex: "uploadStatus",
      key: "uploadStatus",
      width: 120,
      render: (uploadStatus?: string) => (
        <Tag color="success">{uploadStatus === "RECEIVED" ? "已接收" : uploadStatus || "已接收"}</Tag>
      ),
    },
    {
      title: "知识源索引",
      dataIndex: "status",
      key: "status",
      width: 260,
      render: (status: string | undefined, record: SkillVO) => {
        const currentStatus = status || "INDEXING";
        const total = record.totalDocuments ?? 0;
        const completed = record.completedDocuments ?? 0;
        const failed = record.failedDocuments ?? 0;
        const progress = record.indexProgress ?? 0;
        return (
          <div>
            <div className="mb-1 flex items-center justify-between gap-2">
              <Tag color={statusColor[currentStatus] || "default"}>
                {statusText[currentStatus] || currentStatus}
              </Tag>
              <Text type="secondary" className="text-xs">
                {completed} / {total} 已完成
              </Text>
            </div>
            <Progress
              percent={progress}
              size="small"
              status={currentStatus === "FAILED" ? "exception" : undefined}
              showInfo={false}
            />
            {failed > 0 && (
              <Text type="danger" className="mt-1 block text-xs">
                {failed} 个文档索引失败
              </Text>
            )}
          </div>
        );
      },
    },
    {
      title: "扩展资源",
      key: "runtime",
      width: 150,
      render: (_: unknown, record: SkillVO) => (
        <div className="space-y-1">
          <Tag color={(record.scriptCount ?? 0) > 0 ? "blue" : "default"}>
            脚本 {record.scriptCount ?? 0}
          </Tag>
          <Tag color={(record.assetCount ?? 0) > 0 ? "cyan" : "default"}>
            Asset {record.assetCount ?? 0}
          </Tag>
        </div>
      ),
    },
    {
      title: "操作",
      key: "action",
      width: 100,
      render: (_: unknown, record: SkillVO) => (
        <Popconfirm
          title="确定删除这个 Skill 吗？"
          description="删除后会同时删除它的内置知识源。"
          okText="确定"
          cancelText="取消"
          onConfirm={() => deleteSkillHandle(record.id)}
        >
          <Button type="text" danger icon={<DeleteOutlined />} size="small">
            删除
          </Button>
        </Popconfirm>
      ),
    },
  ];

  return (
    <div className="flex h-full flex-col overflow-y-auto p-6">
      <div className="mx-auto w-full max-w-6xl">
        <div className="mb-3">
          <Card>
            <div className="flex items-start gap-4">
              <div className="flex h-16 w-16 shrink-0 items-center justify-center rounded-lg bg-gradient-to-br from-cyan-100 to-indigo-100 text-3xl">
                <FileZipOutlined />
              </div>
              <div className="flex-1">
                <Title level={3} className="mb-2">
                  Skill 管理
                </Title>
                <Paragraph className="mb-0 text-gray-600">
                  上传 zip 格式 Skill 包。后端会校验 SKILL.md/skill.md 或 README.md，并把 Skill 自带 references 文档作为内置知识源索引。
                </Paragraph>
              </div>
            </div>
          </Card>
        </div>

        <div className="mb-3">
          <Card title="上传 Skill">
            <Upload
              customRequest={handleUpload}
              showUploadList={false}
              accept=".zip"
              disabled={uploading}
            >
              <Button
                type="primary"
                icon={<UploadOutlined />}
                loading={uploading}
                size="large"
              >
                选择 zip 上传
              </Button>
            </Upload>
            <Text type="secondary" className="mt-2 block text-xs">
              必须包含 SKILL.md、skill.md 或 README.md；任意目录下的 Markdown/PDF 会归一化到 references 并进入 Skill 知识源；脚本和静态资源会保留原始路径注册，避免内部相对路径失效。
            </Text>
          </Card>
        </div>

        <Card title={`Skill 列表 (${skills.length})`}>
          {skills.length === 0 && !loading ? (
            <Empty description="暂无 Skill" />
          ) : (
            <Table
              columns={columns}
              dataSource={skills}
              loading={loading}
              rowKey="id"
              pagination={{ pageSize: 8 }}
            />
          )}
        </Card>
      </div>
    </div>
  );
};

export default SkillView;
