import { useRef, useState, type DragEvent } from "react";
import { api, ApiError, type DocumentInfo } from "../api";
import { fileSize, plural } from "../format";

interface Upload {
  key: string;
  name: string;
  progress: number;
  phase: "waiting" | "uploading" | "indexing" | "failed";
  error?: string;
}

interface Props {
  documents: DocumentInfo[];
  selected: Set<string>;
  maxUploadBytes: number;
  onToggle: (id: string) => void;
  onUploaded: (doc: DocumentInfo) => void;
  onDeleted: (id: string) => void;
  onAuthError: (error: unknown) => boolean;
}

export function Library({ documents, selected, maxUploadBytes, onToggle, onUploaded, onDeleted, onAuthError }: Props) {
  const [uploads, setUploads] = useState<Upload[]>([]);
  const [status, setStatus] = useState("");
  const [dragging, setDragging] = useState(false);
  const [confirming, setConfirming] = useState<string | null>(null);
  const [deleteError, setDeleteError] = useState<{ id: string; message: string } | null>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const queue = useRef(Promise.resolve());

  const update = (key: string, patch: Partial<Upload>) =>
    setUploads((list) => list.map((u) => (u.key === key ? { ...u, ...patch } : u)));

  function addFiles(files: FileList | null) {
    if (!files) return;
    for (const file of Array.from(files)) {
      const key = `${file.name}-${file.size}-${Date.now()}-${Math.random()}`;
      const problem = !file.name.toLowerCase().endsWith(".pdf")
        ? "Only PDF files can be added."
        : maxUploadBytes > 0 && file.size > maxUploadBytes
          ? `This file is larger than the ${fileSize(maxUploadBytes)} limit.`
          : undefined;
      setUploads((list) => [
        ...list,
        { key, name: file.name, progress: 0, phase: problem ? "failed" : "waiting", error: problem },
      ]);
      if (!problem) {
        // One upload at a time keeps progress readable and is gentler on the embedding quota.
        queue.current = queue.current.then(() => send(key, file));
      }
    }
    if (inputRef.current) inputRef.current.value = "";
  }

  async function send(key: string, file: File) {
    update(key, { phase: "uploading" });
    try {
      const result = await api.upload(file, (fraction) =>
        update(key, fraction >= 1 ? { progress: 1, phase: "indexing" } : { progress: fraction }),
      );
      setUploads((list) => list.filter((u) => u.key !== key));
      onUploaded(result.document);
      setStatus(result.message);
    } catch (error) {
      if (onAuthError(error)) return;
      const message =
        error instanceof ApiError && error.code === "DUPLICATE_DOCUMENT"
          ? `This file is already in your library as ${String(error.body.existingDocumentName)}.`
          : error instanceof Error
            ? error.message
            : "The upload failed.";
      update(key, { phase: "failed", error: message });
    }
  }

  async function remove(doc: DocumentInfo) {
    setConfirming(null);
    setDeleteError(null);
    try {
      await api.deleteDocument(doc.id);
      onDeleted(doc.id);
      setStatus(`Deleted ${doc.name}.`);
    } catch (error) {
      if (onAuthError(error)) return;
      if (error instanceof ApiError && error.status === 404) {
        onDeleted(doc.id);
        return;
      }
      setDeleteError({ id: doc.id, message: error instanceof Error ? error.message : "Couldn't delete it." });
    }
  }

  function onDrop(event: DragEvent) {
    event.preventDefault();
    setDragging(false);
    addFiles(event.dataTransfer.files);
  }

  return (
    <aside className="library" aria-labelledby="library-title">
      <div className="library-inner">
        <div className="library-head">
          <h2 id="library-title">Library</h2>
          <span className="library-count">{plural(documents.length, "document")}</span>
        </div>

        <label
          className={`dropzone${dragging ? " is-dragging" : ""}`}
          onDragOver={(e) => {
            e.preventDefault();
            setDragging(true);
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={onDrop}
        >
          <input
            ref={inputRef}
            className="visually-hidden"
            type="file"
            accept="application/pdf,.pdf"
            multiple
            onChange={(e) => addFiles(e.target.files)}
          />
          <span className="dropzone-title">Add PDFs</span>
          <span className="dropzone-hint">
            Drop files here or click to choose. PDFs with selectable text, up to {fileSize(maxUploadBytes)} each.
          </span>
        </label>

        <p className="library-status" aria-live="polite">
          {status}
        </p>

        {uploads.length > 0 && (
          <ul className="uploads" aria-label="Uploads">
            {uploads.map((u) => (
              <li key={u.key} className={`upload is-${u.phase}`}>
                <span className="upload-name">{u.name}</span>
                {u.phase === "failed" ? (
                  <>
                    <span className="error-text">{u.error}</span>
                    <button
                      className="text-button"
                      onClick={() => setUploads((list) => list.filter((x) => x.key !== u.key))}
                    >
                      Dismiss
                    </button>
                  </>
                ) : (
                  <>
                    <span className="upload-phase">
                      {u.phase === "waiting" && "Waiting"}
                      {u.phase === "uploading" && `Uploading ${Math.round(u.progress * 100)}%`}
                      {u.phase === "indexing" && "Reading and indexing pages"}
                    </span>
                    <span
                      className="meter"
                      role="progressbar"
                      aria-label={`Progress for ${u.name}`}
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={u.phase === "indexing" ? undefined : Math.round(u.progress * 100)}
                    >
                      <span
                        className={u.phase === "indexing" ? "meter-fill is-indeterminate" : "meter-fill"}
                        style={u.phase === "indexing" ? undefined : { width: `${u.progress * 100}%` }}
                      />
                    </span>
                  </>
                )}
              </li>
            ))}
          </ul>
        )}

        {documents.length === 0 && uploads.length === 0 ? (
          <p className="library-empty">Your indexed PDFs will appear here.</p>
        ) : (
          <ul className="documents">
            {documents.map((doc) => (
              <li key={doc.id} className={`document${selected.has(doc.id) ? " is-selected" : ""}`}>
                <input
                  id={`doc-${doc.id}`}
                  type="checkbox"
                  checked={selected.has(doc.id)}
                  onChange={() => onToggle(doc.id)}
                />
                <label htmlFor={`doc-${doc.id}`} className="document-name">
                  {doc.name}
                </label>
                <span className="document-meta">
                  {plural(doc.pageCount, "page")}, {plural(doc.chunkCount, "passage")}, {fileSize(doc.sizeBytes)}
                </span>
                {confirming === doc.id ? (
                  <span className="document-confirm">
                    <span>Delete this document?</span>
                    <button className="text-button is-danger" onClick={() => void remove(doc)}>
                      Delete
                    </button>
                    <button className="text-button" onClick={() => setConfirming(null)}>
                      Keep
                    </button>
                  </span>
                ) : (
                  <button
                    className="text-button document-delete"
                    aria-label={`Delete ${doc.name}`}
                    onClick={() => setConfirming(doc.id)}
                  >
                    Delete
                  </button>
                )}
                {deleteError?.id === doc.id && <span className="error-text">{deleteError.message}</span>}
              </li>
            ))}
          </ul>
        )}

        {documents.length > 1 && <p className="library-hint">Tick documents to ask about only those.</p>}
      </div>
    </aside>
  );
}
