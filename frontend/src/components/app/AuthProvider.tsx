"use client";

/*
 * Holds the signed-in user for the whole app and exposes login / register / logout.
 *
 * On first load the status is "loading" while it tries POST /auth/refresh: if the HttpOnly refresh cookie is still
 * valid, the user is signed in again without typing a password (a page reload does not log you out). Then it
 * becomes "authenticated" or "anonymous". Pages wait for that answer instead of flashing the login screen.
 *
 * Security notes: the access token lives only in lib/api's memory; this component never stores tokens in
 * localStorage/sessionStorage. Logout revokes the refresh token on the server and clears the cookie.
 */
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { api, refreshSession, setAccessToken, setSessionLostHandler } from "@/lib/api";
import type { TokenResponse, User } from "@/lib/types";

type Status = "loading" | "authenticated" | "anonymous";

interface AuthContextValue {
  status: Status;
  user: User | null;
  login: (email: string, password: string) => Promise<void>;
  register: (email: string, password: string, displayName: string) => Promise<void>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [status, setStatus] = useState<Status>("loading");
  const [user, setUser] = useState<User | null>(null);

  const signedOut = useCallback(() => {
    setAccessToken(null);
    setUser(null);
    setStatus("anonymous");
  }, []);

  useEffect(() => {
    setSessionLostHandler(signedOut);
    let cancelled = false;
    refreshSession().then((session) => {
      if (cancelled) return;
      if (session) {
        setUser(session.user);
        setStatus("authenticated");
      } else {
        signedOut();
      }
    });
    return () => {
      cancelled = true;
      setSessionLostHandler(null);
    };
  }, [signedOut]);

  const login = useCallback(async (email: string, password: string) => {
    const session = await api<TokenResponse>("/auth/login", { method: "POST", body: { email, password } });
    setAccessToken(session.accessToken);
    setUser(session.user);
    setStatus("authenticated");
  }, []);

  const register = useCallback(
    async (email: string, password: string, displayName: string) => {
      await api<User>("/auth/register", { method: "POST", body: { email, password, displayName } });
      await login(email, password);
    },
    [login],
  );

  const logout = useCallback(async () => {
    try {
      await api<void>("/auth/logout", { method: "POST" });
    } finally {
      signedOut();
    }
  }, [signedOut]);

  const value = useMemo(() => ({ status, user, login, register, logout }), [status, user, login, register, logout]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside <AuthProvider>");
  return ctx;
}
