import { useCallback, useEffect, useState } from "react";
import { api, ApiError, hasAccessKey, setAccessKey, type DocumentInfo, type Health } from "./api";
import { Library } from "./components/Library";
import { AskPanel } from "./components/AskPanel";
import { AccessKeyForm } from "./components/AccessKeyForm";

type Phase =
  | { kind: "connecting" }
  | { kind: "unreachable"; message: string }
  | { kind: "locked"; message?: string }
  | { kind: "ready" };

export default function App() {
  const [phase, setPhase] = useState<Phase>({ kind: "connecting" });
  const [health, setHealth] = useState<Health | null>(null);
  const [documents, setDocuments] = useState<DocumentInfo[]>([]);
  const [selected, setSelected] = useState<Set<string>>(new Set());

  const lock = useCallback((message?: string) => {
    setAccessKey(null);
    setPhase({ kind: "locked", message });
  }, []);

  /** Returns true when the error meant "access key missing or wrong" and was handled. */
  const handleAuthError = useCallback(
    (error: unknown) => {
      if (error instanceof ApiError && error.status === 401) {
        lock(error.message);
        return true;
      }
      return false;
    },
    [lock],
  );

  const connect = useCallback(async () => {
    setPhase({ kind: "connecting" });
    try {
      const h = await api.health();
      setHealth(h);
      if (h.authRequired && !hasAccessKey()) {
        setPhase({ kind: "locked" });
        return;
      }
      setDocuments(await api.listDocuments());
      setPhase({ kind: "ready" });
    } catch (error) {
      if (handleAuthError(error)) return;
      setPhase({ kind: "unreachable", message: error instanceof Error ? error.message : String(error) });
    }
  }, [handleAuthError]);

  useEffect(() => {
    void connect();
  }, [connect]);

  const upsertDocument = useCallback((doc: DocumentInfo) => {
    setDocuments((docs) => [doc, ...docs.filter((d) => d.id !== doc.id)]);
  }, []);

  const removeDocument = useCallback((id: string) => {
    setDocuments((docs) => docs.filter((d) => d.id !== id));
    setSelected((ids) => {
      const next = new Set(ids);
      next.delete(id);
      return next;
    });
  }, []);

  const toggle = useCallback((id: string) => {
    setSelected((ids) => {
      const next = new Set(ids);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }, []);

  return (
    <div className="app">
      <header className="masthead">
        <a className="wordmark" href="/">
          <svg aria-hidden="true" viewBox="0 0 32 32" width="26" height="26">
            <rect x="5" y="3" width="20" height="26" rx="2.5" fill="var(--surface)" stroke="currentColor" strokeWidth="2" />
            <rect x="9" y="11" width="12" height="4" fill="var(--highlight)" />
            <path d="M9 9h12M9 13h12M9 18h12M9 22h8" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" />
          </svg>
          DocuMind
        </a>
        {health?.aiProvider === "fake" && (
          <p className="masthead-note">Offline mode: answers quote passages without calling a model.</p>
        )}
        {health?.authRequired && phase.kind === "ready" && (
          <button className="text-button" onClick={() => lock()}>
            Forget access key
          </button>
        )}
      </header>

      {phase.kind === "connecting" && <p className="status-page">Connecting to the server…</p>}

      {phase.kind === "unreachable" && (
        <div className="status-page" role="alert">
          <h1>The server isn't responding</h1>
          <p>{phase.message}</p>
          <button className="button" onClick={() => void connect()}>
            Try again
          </button>
        </div>
      )}

      {phase.kind === "locked" && (
        <AccessKeyForm
          message={phase.message}
          onSubmit={(key) => {
            setAccessKey(key);
            void connect();
          }}
        />
      )}

      {phase.kind === "ready" && health && (
        <div className="workspace">
          <Library
            documents={documents}
            selected={selected}
            maxUploadBytes={health.maxUploadBytes}
            onToggle={toggle}
            onUploaded={upsertDocument}
            onDeleted={removeDocument}
            onAuthError={handleAuthError}
          />
          <AskPanel
            documents={documents}
            selected={selected}
            onClearSelection={() => setSelected(new Set())}
            onAuthError={handleAuthError}
          />
        </div>
      )}
    </div>
  );
}
