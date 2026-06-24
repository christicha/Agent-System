import { useState } from "react";
import { Button, Card, Form, Input, Segmented, Typography, message } from "antd";
import { LockOutlined, MailOutlined, SafetyCertificateOutlined } from "@ant-design/icons";
import {
  login,
  loginWithEmailCode,
  register,
  sendLoginEmailCode,
  sendRegisterEmailCode,
  type AuthResponse,
} from "../../api/api.ts";

type AuthMode = "password" | "code" | "register";

interface AuthViewProps {
  onAuthed: (auth: AuthResponse) => void;
}

interface AuthFormValues {
  email: string;
  password?: string;
  verificationCode?: string;
}

export default function AuthView({ onAuthed }: AuthViewProps) {
  const [mode, setMode] = useState<AuthMode>("password");
  const [loading, setLoading] = useState(false);
  const [sendingCode, setSendingCode] = useState(false);
  const [form] = Form.useForm<AuthFormValues>();

  const needsPassword = mode === "password" || mode === "register";
  const needsCode = mode === "code" || mode === "register";

  async function handleSendCode() {
    try {
      const email = form.getFieldValue("email");
      if (!email) {
        message.warning("请先输入邮箱");
        return;
      }
      setSendingCode(true);
      if (mode === "register") {
        await sendRegisterEmailCode(email);
      } else {
        await sendLoginEmailCode(email);
      }
      message.success("验证码已发送");
    } finally {
      setSendingCode(false);
    }
  }

  async function handleSubmit(values: AuthFormValues) {
    try {
      setLoading(true);
      let auth: AuthResponse;
      if (mode === "register") {
        auth = await register({
          email: values.email,
          password: values.password || "",
          verificationCode: values.verificationCode || "",
        });
      } else if (mode === "code") {
        auth = await loginWithEmailCode({
          email: values.email,
          verificationCode: values.verificationCode || "",
        });
      } else {
        auth = await login({
          email: values.email,
          password: values.password || "",
        });
      }
      onAuthed(auth);
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="min-h-screen bg-[#f7f8fb] flex items-center justify-center px-4">
      <Card className="w-full max-w-[420px] shadow-sm" styles={{ body: { padding: 28 } }}>
        <div className="mb-6">
          <Typography.Title level={3} className="!mb-1">
            JChatMind
          </Typography.Title>
          <Typography.Text type="secondary">登录后管理你的智能体和知识库</Typography.Text>
        </div>

        <Segmented
          block
          value={mode}
          onChange={(value) => {
            setMode(value as AuthMode);
            form.resetFields(["password", "verificationCode"]);
          }}
          options={[
            { label: "密码登录", value: "password" },
            { label: "验证码登录", value: "code" },
            { label: "注册", value: "register" },
          ]}
          className="mb-5"
        />

        <Form form={form} layout="vertical" onFinish={handleSubmit}>
          <Form.Item
            name="email"
            label="邮箱"
            rules={[
              { required: true, message: "请输入邮箱" },
              { type: "email", message: "邮箱格式不正确" },
            ]}
          >
            <Input prefix={<MailOutlined />} placeholder="name@example.com" />
          </Form.Item>

          {needsPassword && (
            <Form.Item
              name="password"
              label="密码"
              rules={[
                { required: true, message: "请输入密码" },
                { min: 8, message: "密码至少 8 位" },
              ]}
            >
              <Input.Password prefix={<LockOutlined />} placeholder="至少 8 位" />
            </Form.Item>
          )}

          {needsCode && (
            <Form.Item label="邮箱验证码" required>
              <div className="flex gap-2">
                <Form.Item
                  name="verificationCode"
                  noStyle
                  rules={[
                    { required: true, message: "请输入验证码" },
                    { len: 6, message: "验证码为 6 位" },
                  ]}
                >
                  <Input
                    prefix={<SafetyCertificateOutlined />}
                    placeholder="6 位验证码"
                    maxLength={6}
                  />
                </Form.Item>
                <Button loading={sendingCode} onClick={handleSendCode}>
                  发送验证码
                </Button>
              </div>
            </Form.Item>
          )}

          <Button type="primary" htmlType="submit" block loading={loading}>
            {mode === "register" ? "注册并登录" : "登录"}
          </Button>
        </Form>
      </Card>
    </div>
  );
}
