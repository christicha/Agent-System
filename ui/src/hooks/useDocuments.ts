import { useEffect, useState, useCallback } from "react";
import {
  type DocumentVO,
  getDocumentsByKbId,
  deleteDocument,
} from "../api/api.ts";

export function useDocuments(kbId: string | undefined) {
  const [documents, setDocuments] = useState<DocumentVO[]>([]);
  const [loading, setLoading] = useState(false);

  const fetchDocuments = useCallback(async () => {
    if (!kbId) {
      setDocuments([]);
      return;
    }

    setLoading(true);
    try {
      const resp = await getDocumentsByKbId(kbId);
      setDocuments(resp.documents);
    } finally {
      setLoading(false);
    }
  }, [kbId]);

  useEffect(() => {
    fetchDocuments();
  }, [fetchDocuments]);

  useEffect(() => {
    const hasProcessingDocument = documents.some((document) =>
      ["PENDING", "PARSING", "INDEXING", "EMBEDDING"].includes(document.status || ""),
    );
    if (!kbId || !hasProcessingDocument) {
      return;
    }

    const timer = window.setInterval(() => {
      fetchDocuments();
    }, 2000);
    return () => window.clearInterval(timer);
  }, [documents, fetchDocuments, kbId]);

  const deleteDocumentHandle = async (documentId: string) => {
    await deleteDocument(documentId);
    await fetchDocuments();
  };

  return {
    documents,
    loading,
    refreshDocuments: fetchDocuments,
    deleteDocument: deleteDocumentHandle,
  };
}

