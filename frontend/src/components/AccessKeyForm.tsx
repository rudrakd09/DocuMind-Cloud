import { useState, type FormEvent } from "react";

export function AccessKeyForm({ message, onSubmit }: { message?: string; onSubmit: (key: string) => void }) {
  const [key, setKey] = useState("");

  function submit(event: FormEvent) {
    event.preventDefault();
    if (key.trim()) onSubmit(key.trim());
  }

  return (
    <form className="status-page access-form" onSubmit={submit}>
      <h1>Enter the access key</h1>
      <p>This DocuMind server is private. Ask its owner for the key.</p>
      <label htmlFor="access-key">Access key</label>
      <input
        id="access-key"
        type="password"
        autoComplete="current-password"
        value={key}
        onChange={(e) => setKey(e.target.value)}
        aria-describedby={message ? "access-error" : undefined}
        autoFocus
      />
      {message && (
        <p id="access-error" className="error-text" role="alert">
          {message}
        </p>
      )}
      <button className="button" type="submit" disabled={!key.trim()}>
        Unlock
      </button>
    </form>
  );
}
