import { Children, useRef, useState, type ReactNode } from "react";
import Markdown, { type Components } from "react-markdown";
import type { Source } from "../api";
import { pageLabel } from "../format";
import type { Exchange } from "./AskPanel";

const CITATION = /\[(\d+(?:\s*,\s*\d+)*)\]/g;
const LONG_PASSAGE = 360;

export function AnswerView({ exchange, onRetry }: { exchange: Exchange; onRetry: () => void }) {
  const [active, setActive] = useState<number | null>(null);
  const [copied, setCopied] = useState(false);
  const notesRef = useRef<HTMLOListElement>(null);
  const sources = exchange.result?.sources ?? [];

  function activate(number: number) {
    setActive(number);
    notesRef.current
      ?.querySelector(`[data-source="${number}"]`)
      ?.scrollIntoView({ block: "nearest", behavior: matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth" });
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(exchange.result?.answer ?? "");
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  }

  // Nested elements (strong, em, li) have their own overrides below, so only text needs handling here.
  const withCitations = (children: ReactNode): ReactNode =>
    Children.map(children, (child) =>
      typeof child === "string" ? linkCitations(child, sources.length, active, activate) : child,
    );

  const components: Components = {
    p: ({ children }) => <p>{withCitations(children)}</p>,
    li: ({ children }) => <li>{withCitations(children)}</li>,
    strong: ({ children }) => <strong>{withCitations(children)}</strong>,
    em: ({ children }) => <em>{withCitations(children)}</em>,
    a: ({ children, href }) => (
      <a href={href} target="_blank" rel="noreferrer noopener">
        {children}
      </a>
    ),
    h1: ({ children }) => <p className="answer-heading">{children}</p>,
    h2: ({ children }) => <p className="answer-heading">{children}</p>,
    h3: ({ children }) => <p className="answer-heading">{children}</p>,
    img: () => null,
  };

  return (
    <article className="exchange" aria-busy={exchange.status === "pending"}>
      <h3 className="exchange-question">{exchange.question}</h3>
      {exchange.limitedTo.length > 0 && (
        <p className="exchange-scope">Limited to {exchange.limitedTo.join(", ")}</p>
      )}

      {exchange.status === "pending" && (
        <p className="exchange-pending" role="status">
          Reading the most relevant passages…
        </p>
      )}

      {exchange.status === "failed" && (
        <div className="exchange-error" role="alert">
          <p>{exchange.error}</p>
          <button className="text-button" onClick={onRetry}>
            Try again
          </button>
        </div>
      )}

      {exchange.status === "done" && exchange.result && (
        <div className={sources.length ? "exchange-body" : "exchange-body is-bare"}>
          <div className="answer">
            <Markdown components={components} skipHtml>
              {exchange.result.answer}
            </Markdown>
            <button className="text-button answer-copy" onClick={() => void copy()}>
              {copied ? "Copied" : "Copy answer"}
            </button>
          </div>

          {sources.length > 0 && (
            <ol className="notes" ref={notesRef} aria-label="Sources">
              {sources.map((source) => (
                <Note key={source.number} source={source} active={active === source.number} />
              ))}
            </ol>
          )}
        </div>
      )}
    </article>
  );
}

function Note({ source, active }: { source: Source; active: boolean }) {
  const [expanded, setExpanded] = useState(false);
  const text = reflow(source.text);
  const long = text.length > LONG_PASSAGE;

  return (
    <li className={active ? "note is-active" : "note"} data-source={source.number}>
      <span className="note-number" aria-hidden="true">
        {source.number}
      </span>
      <p className="note-where">
        <span className="visually-hidden">Source {source.number}: </span>
        {source.documentName}, {pageLabel(source.pageStart, source.pageEnd)}
      </p>
      <p className={long && !expanded ? "note-text is-clamped" : "note-text"}>
        <span className="note-mark">{text}</span>
      </p>
      {long && (
        <button className="text-button" onClick={() => setExpanded((v) => !v)} aria-expanded={expanded}>
          {expanded ? "Show less" : "Show the full passage"}
        </button>
      )}
    </li>
  );
}

/** PDF text breaks at every printed line; keep one break per paragraph and join the rest. */
function reflow(text: string): string {
  return text
    .split(/\n[ \t]*\n\s*/)
    .map((paragraph) => paragraph.replace(/\s*\n\s*/g, " "))
    .join("\n");
}

function linkCitations(text: string, count: number, active: number | null, activate: (n: number) => void): ReactNode {
  const parts: ReactNode[] = [];
  let last = 0;
  for (const match of text.matchAll(CITATION)) {
    const numbers = match[1].split(",").map((n) => Number(n.trim()));
    if (numbers.some((n) => n < 1 || n > count)) continue;
    parts.push(text.slice(last, match.index));
    numbers.forEach((n) =>
      parts.push(
        <button
          key={`${match.index}-${n}`}
          type="button"
          className={active === n ? "cite is-active" : "cite"}
          onClick={() => activate(n)}
          aria-label={`Show source ${n}`}
        >
          {n}
        </button>,
      ),
    );
    last = match.index + match[0].length;
  }
  if (parts.length === 0) return text;
  parts.push(text.slice(last));
  return parts;
}
