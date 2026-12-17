import { useRef, useState, type FormEvent, type KeyboardEvent } from "react";
import { api, type AskResult, type DocumentInfo } from "../api";
import { plural } from "../format";
import { AnswerView } from "./AnswerView";

export interface Exchange {
  id: number;
  question: string;
  documentIds: string[];
  limitedTo: string[];
  status: "pending" | "done" | "failed";
  result?: AskResult;
  error?: string;
}

interface Props {
  documents: DocumentInfo[];
  selected: Set<string>;
  onClearSelection: () => void;
  onAuthError: (error: unknown) => boolean;
}

export function AskPanel({ documents, selected, onClearSelection, onAuthError }: Props) {
  const [question, setQuestion] = useState("");
  const [exchanges, setExchanges] = useState<Exchange[]>([]);
  const nextId = useRef(1);

  const scoped = documents.filter((d) => selected.has(d.id));
  const busy = exchanges.some((e) => e.status === "pending");
  const canAsk = question.trim().length > 0 && documents.length > 0 && !busy;

  async function run(exchange: Exchange) {
    setExchanges((list) => list.map((e) => (e.id === exchange.id ? { ...exchange, status: "pending" } : e)));
    try {
      const result = await api.ask(exchange.question, exchange.documentIds);
      setExchanges((list) => list.map((e) => (e.id === exchange.id ? { ...e, status: "done", result } : e)));
    } catch (error) {
      if (onAuthError(error)) return;
      const message = error instanceof Error ? error.message : "The question couldn't be answered.";
      setExchanges((list) => list.map((e) => (e.id === exchange.id ? { ...e, status: "failed", error: message } : e)));
    }
  }

  function submit(event?: FormEvent) {
    event?.preventDefault();
    if (!canAsk) return;
    const exchange: Exchange = {
      id: nextId.current++,
      question: question.trim(),
      documentIds: scoped.map((d) => d.id),
      limitedTo: scoped.map((d) => d.name),
      status: "pending",
    };
    setExchanges((list) => [exchange, ...list]);
    setQuestion("");
    void run(exchange);
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      submit();
    }
  }

  const scopeText =
    documents.length === 0
      ? "Your library is empty."
      : scoped.length === 0
        ? documents.length === 1
          ? "Searching your one document."
          : `Searching all ${plural(documents.length, "document")}.`
        : `Searching ${plural(scoped.length, "selected document")}.`;

  return (
    <main className="ask">
      <form className="composer" onSubmit={submit}>
        <label htmlFor="question" className="composer-label">
          Ask about your documents
        </label>
        <textarea
          id="question"
          rows={3}
          maxLength={2000}
          value={question}
          placeholder="What does the report conclude, and what evidence does it give?"
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={onKeyDown}
          disabled={documents.length === 0}
        />
        <div className="composer-foot">
          <p className="composer-scope">
            {scopeText}{" "}
            {scoped.length > 0 && (
              <button type="button" className="text-button" onClick={onClearSelection}>
                Search all documents
              </button>
            )}
          </p>
          <button className="button" type="submit" disabled={!canAsk}>
            {busy ? "Answering…" : "Ask"}
          </button>
        </div>
      </form>

      {exchanges.length === 0 ? (
        <p className="ask-empty">
          {documents.length === 0
            ? "Add a PDF to your library, then ask a question about it. Every answer points to the pages it came from."
            : "Ask anything the documents might answer. Press Enter to send, Shift+Enter for a new line."}
        </p>
      ) : (
        <div className="thread">
          {exchanges.map((exchange) => (
            <AnswerView key={exchange.id} exchange={exchange} onRetry={() => void run(exchange)} />
          ))}
        </div>
      )}
    </main>
  );
}
