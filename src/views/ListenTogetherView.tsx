import React, { useState } from 'react';
import { ArrowLeft, Copy, LogOut, Play, Pause, Server, Users } from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { usePlayer } from '../state/PlayerContext';
import { formatDuration } from '../types/models';

export const ListenTogetherView: React.FC = () => {
  const {
    party,
    partyServerUrl,
    setPartyServerUrl,
    createParty,
    joinParty,
    leaveParty,
    togglePartyHostOnly,
    songMap,
    positionSec,
    isPlaying,
    togglePlay,
    goBack,
    showNotice,
  } = usePlayer();

  const [nickname, setNickname] = useState('Listener');
  const [maxMembers, setMaxMembers] = useState(5);
  const [codeInput, setCodeInput] = useState('');
  const [editingServer, setEditingServer] = useState(false);

  const partySong = party ? songMap[party.currentSongId] : null;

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

      <div>
        <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white">
          Listen Together
        </h1>
        <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
          One party, one code, up to five listeners synced together
        </p>
      </div>

      {/* Server URL row */}
      <div className="rounded-2xl border border-black/[0.06] bg-[#F7F7F9] p-4 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
        <div className="flex items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-3">
            <Server size={18} className="shrink-0 text-[#FA233B]" />
            <div className="min-w-0">
              <p className="text-xs font-medium text-[#6E6E73] dark:text-[#8E8E93]">Party server</p>
              {editingServer ? (
                <input
                  type="url"
                  value={partyServerUrl}
                  onChange={(e) => setPartyServerUrl(e.target.value)}
                  className="mt-1 w-full rounded-lg border border-black/10 bg-white px-2.5 py-1 text-xs text-black dark:border-white/10 dark:bg-black dark:text-white"
                />
              ) : (
                <p className="truncate font-mono text-xs text-black dark:text-white">
                  {partyServerUrl}
                </p>
              )}
            </div>
          </div>
          <button
            type="button"
            onClick={() => setEditingServer((v) => !v)}
            className="whitespace-nowrap rounded-lg px-3 py-1.5 text-xs font-semibold text-[#FA233B] hover:bg-[#FA233B]/10"
          >
            {editingServer ? 'Save' : 'Edit'}
          </button>
        </div>
      </div>

      {!party ? (
        <div className="grid grid-cols-1 gap-5 md:grid-cols-2">
          {/* Create */}
          <div className="space-y-4 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
            <h2 className="font-display text-lg font-bold text-black dark:text-white">
              Start a Party
            </h2>
            <div className="space-y-3">
              <div>
                <label className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Your name</label>
                <input
                  type="text"
                  value={nickname}
                  onChange={(e) => setNickname(e.target.value)}
                  className="mt-1 w-full rounded-xl border border-black/10 bg-white px-3 py-2 text-sm text-black dark:border-white/10 dark:bg-black dark:text-white"
                />
              </div>
              <div>
                <label className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                  Max members ({maxMembers})
                </label>
                <input
                  type="range"
                  min={2}
                  max={5}
                  value={maxMembers}
                  onChange={(e) => setMaxMembers(Number(e.target.value))}
                  className="bc-slider mt-2 w-full"
                />
              </div>
              <button
                type="button"
                onClick={() => createParty(nickname, maxMembers)}
                className="w-full rounded-xl bg-[#FA233B] py-2.5 text-sm font-semibold text-white hover:opacity-90"
              >
                Create Party
              </button>
            </div>
          </div>

          {/* Join */}
          <div className="space-y-4 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
            <h2 className="font-display text-lg font-bold text-black dark:text-white">
              Join with Code
            </h2>
            <div className="space-y-3">
              <div>
                <label className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Party code</label>
                <input
                  type="text"
                  value={codeInput}
                  onChange={(e) => setCodeInput(e.target.value.toUpperCase())}
                  placeholder="EX: B7K9QM"
                  maxLength={8}
                  className="mt-1 w-full rounded-xl border border-black/10 bg-white px-3 py-2 font-mono text-sm uppercase tracking-widest text-black dark:border-white/10 dark:bg-black dark:text-white"
                />
              </div>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                Web preview runs a local party room simulation for testing playback controls and invites.
              </p>
              <button
                type="button"
                onClick={() => joinParty(codeInput, nickname)}
                className="w-full rounded-xl bg-black py-2.5 text-sm font-semibold text-white dark:bg-white dark:text-black"
              >
                Join Party
              </button>
            </div>
          </div>
        </div>
      ) : (
        <div className="space-y-5">
          {/* Active Room Header */}
          <div className="flex flex-wrap items-center justify-between gap-4 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
            <div>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Active party code</p>
              <p className="mt-1 font-mono text-3xl font-extrabold tracking-widest text-black dark:text-white">
                {party.code}
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={() => {
                  void navigator.clipboard?.writeText(`${partyServerUrl}/join/${party.code}`);
                  showNotice('Invite link copied');
                }}
                className="flex items-center gap-2 rounded-xl bg-black px-4 py-2 text-xs font-semibold text-white dark:bg-white dark:text-black"
              >
                <Copy size={14} />
                Copy Invite
              </button>
              <button
                type="button"
                onClick={leaveParty}
                className="flex items-center gap-2 rounded-xl border border-black/10 px-4 py-2 text-xs font-semibold text-[#FA233B] hover:bg-[#FA233B]/10 dark:border-white/10"
              >
                <LogOut size={14} />
                Leave
              </button>
            </div>
          </div>

          {/* Synced Now Playing */}
          {partySong && (
            <div className="flex items-center gap-4 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-4 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
              <Artwork
                src={partySong.thumbnailUrl}
                alt={partySong.title}
                accentColor={partySong.accentColor}
                accentSecondary={partySong.accentSecondary}
                className="h-16 w-16"
                roundedClass="rounded-2xl"
              />
              <div className="min-w-0 flex-1">
                <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                  Now playing · Position {formatDuration(positionSec)}
                </p>
                <p className="truncate text-base font-bold text-black dark:text-white">
                  {partySong.title}
                </p>
                <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                  {partySong.artist}
                </p>
              </div>
              <button
                type="button"
                onClick={togglePlay}
                className="flex h-11 w-11 items-center justify-center rounded-full bg-[#FA233B] text-white"
              >
                {isPlaying ? <Pause size={18} className="fill-current" /> : <Play size={18} className="translate-x-[1px] fill-current" />}
              </button>
            </div>
          )}

          {/* Members */}
          <div className="space-y-3 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
            <div className="flex items-center justify-between">
              <h2 className="flex items-center gap-2 text-sm font-bold text-black dark:text-white">
                <Users size={16} />
                Members ({party.members.length}/{party.maxMembers})
              </h2>
              <button
                type="button"
                onClick={togglePartyHostOnly}
                className="text-xs font-medium text-[#FA233B]"
              >
                Host-only control: {party.hostOnlyControl ? 'On' : 'Off'}
              </button>
            </div>
            <div className="space-y-2">
              {party.members.map((m) => (
                <div key={m.id} className="flex items-center gap-3 rounded-xl px-2 py-1.5">
                  <span
                    className="flex h-9 w-9 items-center justify-center rounded-full text-xs font-bold text-white"
                    style={{ backgroundColor: m.color }}
                  >
                    {m.initials}
                  </span>
                  <div className="min-w-0 flex-1">
                    <p className="text-sm font-semibold text-black dark:text-white">{m.name}</p>
                    <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                      {m.role === 'HOST' ? 'Host' : 'Guest'}
                    </p>
                  </div>
                </div>
              ))}
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
