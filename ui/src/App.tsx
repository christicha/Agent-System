import { BrowserRouter } from "react-router-dom";
import { useEffect, useState } from "react";
import JChatMindLayout from "./components/JChatMindLayout.tsx";
import AuthView from "./components/views/AuthView.tsx";
import { ChatSessionsProvider } from "./contexts/ChatSessionsContext.tsx";
import { clearAuthToken, getAuthToken, setAuthToken } from "./api/http.ts";
import { getCurrentUser, logout, type AuthResponse } from "./api/api.ts";

function App() {
  const [authed, setAuthed] = useState(() => !!getAuthToken());
  const [email, setEmail] = useState("");

  useEffect(() => {
    const handleUnauthorized = () => {
      setAuthed(false);
    };
    window.addEventListener("jchatmind:unauthorized", handleUnauthorized);
    return () => {
      window.removeEventListener("jchatmind:unauthorized", handleUnauthorized);
    };
  }, []);

  useEffect(() => {
    if (!authed) {
      setEmail("");
      return;
    }
    getCurrentUser()
      .then((user) => setEmail(user.email))
      .catch(() => setAuthed(false));
  }, [authed]);

  function handleAuthed(auth: AuthResponse) {
    setAuthToken(auth.token);
    setEmail(auth.email);
    setAuthed(true);
  }

  async function handleLogout() {
    try {
      await logout();
    } finally {
      clearAuthToken();
      setEmail("");
      setAuthed(false);
    }
  }

  if (!authed) {
    clearAuthToken();
    return <AuthView onAuthed={handleAuthed} />;
  }

  return (
    <BrowserRouter>
      <ChatSessionsProvider>
        <JChatMindLayout currentUserEmail={email} onLogout={handleLogout} />
      </ChatSessionsProvider>
    </BrowserRouter>
  );
}

export default App;
