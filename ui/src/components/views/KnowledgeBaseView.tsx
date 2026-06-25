import React, { useEffect, useMemo, useState } from "react";
import { useParams } from "react-router-dom";
import {
  Card,
  Typography,
  Button,
  Upload,
  Table,
  Popconfirm,
  Space,
  message,
  Empty,
  Progress,
  Tag,
} from "antd";
import {
  BookOutlined,
  UploadOutlined,
  DeleteOutlined,
  FileOutlined,
} from "@ant-design/icons";
import type { UploadProps } from "antd";
import { useKnowledgeBases } from "../../hooks/useKnowledgeBases.ts";
import { useDocuments } from "../../hooks/useDocuments.ts";
import { uploadDocument, type DocumentVO } from "../../api/api.ts";

const { Title, Text, Paragraph } = Typography;

const PROCESSING_STATUSES = new Set(["PENDING", "PARSING", "INDEXING", "EMBEDDING"]);
const PROGRESS_FLOOR_BY_STATUS: Record<string, number> = {
  PENDING: 5,
  PARSING: 15,
  INDEXING: 45,
  EMBEDDING: 45,
};
const PROGRESS_CAP_BY_STATUS: Record<string, number> = {
  PENDING: 20,
  PARSING: 45,
  INDEXING: 95,
  EMBEDDING: 95,
};

function isProcessingStatus(status?: string) {
  return PROCESSING_STATUSES.has(status || "");
}

const KnowledgeBaseView: React.FC = () => {
  const { knowledgeBaseId } = useParams<{ knowledgeBaseId?: string }>();
  const { knowledgeBases } = useKnowledgeBases();
  const { documents, loading, refreshDocuments, deleteDocument } =
    useDocuments(knowledgeBaseId);

  const [uploading, setUploading] = useState(false);
  const [displayProgressById, setDisplayProgressById] = useState<Record<string, number>>({});

  // 查找当前知识库的详细信息
  const currentKnowledgeBase = useMemo(() => {
    if (!knowledgeBaseId) return null;
    return (
      knowledgeBases.find((kb) => kb.knowledgeBaseId === knowledgeBaseId) ||
      null
    );
  }, [knowledgeBaseId, knowledgeBases]);

  useEffect(() => {
    setDisplayProgressById((current) => {
      const next: Record<string, number> = {};
      for (const document of documents) {
        const status = document.status || "PENDING";
        const serverProgress = document.progress ?? 0;
        if (status === "COMPLETED") {
          next[document.id] = 100;
        } else if (status === "FAILED") {
          next[document.id] = 0;
        } else if (isProcessingStatus(status)) {
          next[document.id] = Math.max(
            current[document.id] ?? 0,
            serverProgress,
            PROGRESS_FLOOR_BY_STATUS[status] ?? 5,
          );
        } else {
          next[document.id] = serverProgress;
        }
      }
      return next;
    });
  }, [documents]);

  useEffect(() => {
    const processingDocs = documents.filter((document) =>
      isProcessingStatus(document.status),
    );
    if (processingDocs.length === 0) {
      return;
    }

    const timer = window.setInterval(() => {
      setDisplayProgressById((current) => {
        const next = { ...current };
        for (const document of processingDocs) {
          const status = document.status || "PENDING";
          const cap = PROGRESS_CAP_BY_STATUS[status] ?? 95;
          const currentProgress = next[document.id] ?? document.progress ?? 0;
          next[document.id] = Math.min(currentProgress + 1, cap);
        }
        return next;
      });
    }, 800);

    return () => window.clearInterval(timer);
  }, [documents]);

  // 处理文件上传
  const handleUpload: UploadProps["customRequest"] = async (options) => {
    const { file, onSuccess, onError } = options;

    if (!knowledgeBaseId) {
      message.error("请先选择知识库");
      return;
    }

    setUploading(true);

    try {
      await uploadDocument(knowledgeBaseId, file as File);
      message.success("文档上传成功");
      await refreshDocuments();
      onSuccess?.(file);
    } catch (error) {
      message.error(error instanceof Error ? error.message : "上传失败");
      onError?.(error as Error);
    } finally {
      setUploading(false);
    }
  };

  // 格式化文件大小
  const formatFileSize = (bytes: number): string => {
    if (bytes === 0) return "0 B";
    const k = 1024;
    const sizes = ["B", "KB", "MB", "GB"];
    const i = Math.floor(Math.log(bytes) / Math.log(k));
    return Math.round((bytes / Math.pow(k, i)) * 100) / 100 + " " + sizes[i];
  };

  // 表格列定义
  const renderDocumentStatus = (record: DocumentVO) => {
    const status = record.status || "PENDING";
    if (isProcessingStatus(status)) {
      const displayProgress = displayProgressById[record.id] ?? record.progress ?? 0;
      return (
        <div className="min-w-[140px]">
          <Tag color="processing">{status}</Tag>
          <Progress percent={displayProgress} size="small" status="active" />
        </div>
      );
    }
    if (status === "COMPLETED") {
      return <Tag color="success">COMPLETED</Tag>;
    }
    if (status === "FAILED") {
      return <Tag color="error" title={record.errorMessage}>FAILED</Tag>;
    }
    return <Tag>{status}</Tag>;
  };

  const columns = [
    {
      title: "文件名",
      dataIndex: "filename",
      key: "filename",
      render: (text: string) => (
        <Space>
          <FileOutlined />
          <span>{text}</span>
        </Space>
      ),
    },
    {
      title: "类型",
      dataIndex: "filetype",
      key: "filetype",
      width: 120,
    },
    {
      title: "大小",
      dataIndex: "size",
      key: "size",
      width: 120,
      render: (size: number) => formatFileSize(size),
    },
    {
      title: "状态",
      dataIndex: "status",
      key: "status",
      width: 180,
      render: (_: unknown, record: DocumentVO) => renderDocumentStatus(record),
    },
    {
      title: "操作",
      key: "action",
      width: 100,
      render: (_: unknown, record: DocumentVO) => (
        <Popconfirm
          title="确定要删除这个文档吗？"
          description="删除后将无法恢复"
          onConfirm={() => deleteDocument(record.id)}
          okText="确定"
          cancelText="取消"
        >
          <Button type="text" danger icon={<DeleteOutlined />} size="small">
            删除
          </Button>
        </Popconfirm>
      ),
    },
  ];

  // 未选择知识库时的提示
  if (!knowledgeBaseId) {
    return (
      <div className="flex flex-col h-full items-center justify-center p-6">
        <Empty
          image={<BookOutlined className="text-6xl text-gray-300" />}
          description={
            <div className="mt-4">
              <Title level={4} type="secondary">
                未选择知识库
              </Title>
              <Text type="secondary" className="text-sm">
                请从左侧知识库列表中选择一个知识库查看详情
              </Text>
            </div>
          }
        />
      </div>
    );
  }

  // 知识库不存在
  if (!currentKnowledgeBase) {
    return (
      <div className="flex flex-col h-full items-center justify-center p-6">
        <Empty
          description={
            <div className="mt-4">
              <Title level={4} type="secondary">
                知识库不存在
              </Title>
              <Text type="secondary" className="text-sm">
                请检查知识库 ID 是否正确
              </Text>
            </div>
          }
        />
      </div>
    );
  }

  // 显示知识库详情和文档列表
  return (
    <div className="flex flex-col h-full p-6 overflow-y-auto">
      <div className="max-w-6xl w-full mx-auto">
        <div className="mb-3">
          <Card>
            <div className="flex items-start gap-4">
              <div className="w-16 h-16 rounded-lg bg-gradient-to-br from-blue-200 to-purple-200 flex items-center justify-center text-3xl shrink-0">
                <BookOutlined />
              </div>
              <div className="flex-1">
                <Title level={3} className="mb-2">
                  {currentKnowledgeBase.name}
                </Title>
                {currentKnowledgeBase.description && (
                  <Paragraph className="text-gray-600 mb-0">
                    {currentKnowledgeBase.description}
                  </Paragraph>
                )}
                <Text type="secondary" className="text-sm">
                  知识库 ID: {currentKnowledgeBase.knowledgeBaseId}
                </Text>
              </div>
            </div>
          </Card>
        </div>
        {/* 知识库信息卡片 */}

        <div className="mb-3">
          {/* 上传文档区域 */}
          <Card title="上传文档">
            <Upload
              customRequest={handleUpload}
              showUploadList={false}
              accept=".md,.markdown,.pdf"
              disabled={uploading}
            >
              <Button
                type="primary"
                icon={<UploadOutlined />}
                loading={uploading}
                size="large"
              >
                选择文件上传
              </Button>
            </Upload>
            <Text type="secondary" className="block mt-2 text-xs">
              支持格式: Markdown / PDF
            </Text>
          </Card>
        </div>

        <div className="mb-3">
          {/* 文档列表 */}
          <Card title={`文档列表 (${documents.length})`}>
            {loading ? (
              <div className="text-center py-8">
                <Text type="secondary">加载中...</Text>
              </div>
            ) : documents.length === 0 ? (
              <Empty
                description={<Text type="secondary">暂无文档，请上传文档</Text>}
              />
            ) : (
              <Table
                columns={columns}
                dataSource={documents}
                rowKey="id"
                pagination={{
                  pageSize: 10,
                  // showSizeChanger: true,
                  showTotal: (total) => `共 ${total} 条`,
                }}
              />
            )}
          </Card>
        </div>
      </div>
    </div>
  );
};

export default KnowledgeBaseView;
