import React, { useState } from 'react';
import { ArrowLeft, Plus, Server, Trash2 } from 'lucide-react';
import { usePlayer } from '../state/PlayerContext';

export const SourcesView: React.FC = () => {
  const { sources, toggleSource, updateSource, addAddonSource, removeSource, goBack } = usePlayer();
  const [name, setName] = useState('');
  const [url, setUrl] = useState('');
  const [showAdd, setShowAdd] = useState(false);

  const handleAdd = (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim() || !url.trim()) return;
    addAddonSource(name, url);
    setName('');
    setUrl('');
    setShowAdd(false);
  };

  return (
    <div className="mx-auto max-w-3xl space-y-6 pb-10">
      <button
        type="button"
        onClick={goBack}
        className="flex items-center gap-1.5 text-sm font-medium text-[#6E6E73] hover:text-black dark:text-[#8E8E93] dark:hover:text-white"
      >
        <ArrowLeft size={16} />
        Back
      </button>

      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white">
            Sources
          </h1>
          <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
            Configure audio providers, remote libraries, and custom addons
          </p>
        </div>
        <button
          type="button"
          onClick={() => setShowAdd((v) => !v)}
          className="flex items-center gap-1.5 rounded-full bg-[#FA233B] px-4 py-2 text-xs font-semibold text-white"
        >
          <Plus size={14} />
          Add Addon
        </button>
      </div>

      {showAdd && (
        <form
          onSubmit={handleAdd}
          className="space-y-3 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-5 dark:border-white/[0.08] dark:bg-[#1C1C1E]"
        >
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <input
              type="text"
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="Source name"
              className="rounded-xl border border-black/10 bg-white px-3.5 py-2 text-sm text-black dark:border-white/10 dark:bg-black dark:text-white"
            />
            <input
              type="url"
              value={url}
              onChange={(e) => setUrl(e.target.value)}
              placeholder="https://addon.example.com"
              className="rounded-xl border border-black/10 bg-white px-3.5 py-2 text-sm text-black dark:border-white/10 dark:bg-black dark:text-white"
            />
          </div>
          <div className="flex gap-2">
            <button type="submit" className="rounded-xl bg-[#FA233B] px-4 py-2 text-xs font-semibold text-white">
              Save Source
            </button>
            <button
              type="button"
              onClick={() => setShowAdd(false)}
              className="rounded-xl border border-black/10 px-4 py-2 text-xs font-medium text-black dark:border-white/10 dark:text-white"
            >
              Cancel
            </button>
          </div>
        </form>
      )}

      <div className="space-y-3">
        {sources.map((src) => (
          <div
            key={src.id}
            className="space-y-3 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-5 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85"
          >
            <div className="flex items-start justify-between gap-4">
              <div className="flex items-start gap-3">
                <span className="mt-0.5 flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-black/[0.06] text-[#FA233B] dark:bg-white/10">
                  <Server size={18} />
                </span>
                <div>
                  <p className="font-display text-sm font-bold text-black dark:text-white">
                    {src.name}
                    <span className="ml-2 font-mono text-[11px] font-normal text-[#6E6E73] dark:text-[#8E8E93]">
                      · {src.status === 'CONNECTED' ? 'Ready' : src.status === 'STANDBY' ? 'Off' : 'Needs URL'}
                    </span>
                  </p>
                  <p className="mt-0.5 text-xs text-[#6E6E73] dark:text-[#8E8E93]">{src.note}</p>
                </div>
              </div>
              <div className="flex items-center gap-2">
                {src.kind === 'ADDON' && (
                  <button
                    type="button"
                    onClick={() => removeSource(src.id)}
                    aria-label="Remove source"
                    className="flex h-8 w-8 items-center justify-center rounded-full text-[#6E6E73] hover:text-[#FA233B]"
                  >
                    <Trash2 size={15} />
                  </button>
                )}
                <button
                  type="button"
                  role="switch"
                  aria-checked={src.enabled}
                  onClick={() => toggleSource(src.id)}
                  className={`relative h-7 w-12 rounded-full transition-colors ${
                    src.enabled ? 'bg-[#FA233B]' : 'bg-black/15 dark:bg-white/20'
                  }`}
                >
                  <span
                    className={`absolute top-1 h-5 w-5 rounded-full bg-white shadow transition-transform ${
                      src.enabled ? 'left-6' : 'left-1'
                    }`}
                  />
                </button>
              </div>
            </div>

            {(src.kind === 'WEBDAV' || src.kind === 'SMB' || src.kind === 'ADDON') && (
              <input
                type="text"
                value={src.url}
                onChange={(e) => updateSource(src.id, { url: e.target.value })}
                placeholder={
                  src.kind === 'SMB' ? 'smb://server/share' : 'https://server.example.com/dav'
                }
                className="w-full rounded-xl border border-black/10 bg-white px-3.5 py-2 font-mono text-xs text-black outline-none focus:border-[#FA233B] dark:border-white/10 dark:bg-black dark:text-white"
              />
            )}
          </div>
        ))}
      </div>
    </div>
  );
};
