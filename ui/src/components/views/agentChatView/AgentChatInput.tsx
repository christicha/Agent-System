import React, { useState } from "react";
import { Sender } from "@ant-design/x";

interface AgentChatInputProps {
  onSend: (message: string) => void;
  onCancel?: () => void;
  loading?: boolean;
}

const AgentChatInput: React.FC<AgentChatInputProps> = ({ onSend, onCancel, loading = false }) => {
  const [message, setMessage] = useState("");

  return (
    <Sender
      loading={loading}
      onCancel={onCancel}
      onSubmit={() => {
        const trimmedMessage = message.trim();
        if (!trimmedMessage) {
          return;
        }
        onSend(trimmedMessage);
        setMessage("");
      }}
      placeholder="输入消息..."
      value={message}
      onChange={setMessage}
    />
  );
};

export default AgentChatInput;
