import React from 'react';
import {
  Compass,
  Home,
  Library,
  Radio,
  Search,
  Server,
  Settings,
  SlidersHorizontal,
  Sparkles,
  Users,
} from 'lucide-react';
import { BitChordLogo } from './components/BitChordLogo';
import { MiniPlayer } from './components/MiniPlayer';
import { NowPlayingSheet } from './components/NowPlayingSheet';
import { PlayerProvider, usePlayer } from './state/PlayerContext';
import type { TabId } from './types/models';
import { DetailView } from './views/DetailView';
import { EqualizerView } from './views/EqualizerView';
import { ExploreView } from './views/ExploreView';
import { HomeView } from './views/HomeView';
import { LibraryView } from './views/LibraryView';
import { ListenTogetherView } from './views/ListenTogetherView';
import { RadioView } from './views/RadioView';
import { ReplayView } from './views/ReplayView';
import { SearchView } from './views/SearchView';
import { SettingsView } from './views/SettingsView';
import { SourcesView } from './views/SourcesView';

const MAIN_TABS: { id: TabId; label: string; icon: React.ComponentType<{ size?: number; className?: string }> }[] = [
  { id: 'home', label: 'Home', icon: Home },
  { id: 'explore', label: 'Explore', icon: Compass },
  { id: 'radio', label: 'Radio', icon: Radio },
  { id: 'library', label: 'Library', icon: Library },
  { id: 'search', label: 'Search', icon: Search },
];

const AppShell: React.FC = () => {
  const { route, activeTab, selectTab, navigate, notice } = usePlayer();

  const renderPage = () => {
    switch (route.kind) {
      case 'detail':
        return <DetailView browseId={route.browseId} mode="collection" />;
      case 'downloads':
        return <DetailView mode="downloads" />;
      case 'local_music':
        return <DetailView mode="local_music" />;
      case 'history':
        return <DetailView mode="history" />;
      case 'equalizer':
        return <EqualizerView />;
      case 'replay':
        return <ReplayView />;
      case 'listen_together':
        return <ListenTogetherView />;
      case 'sources':
        return <SourcesView />;
      case 'settings':
        return <SettingsView />;
      case 'tab':
      default:
        switch (activeTab) {
          case 'explore':
            return <ExploreView />;
          case 'radio':
            return <RadioView />;
          case 'library':
            return <LibraryView />;
          case 'search':
            return <SearchView />;
          case 'home':
          default:
            return <HomeView />;
        }
    }
  };

  return (
    <div className="min-h-screen bg-white text-black transition-colors duration-200 dark:bg-black dark:text-white">
      <div className="flex min-h-screen">
        {/* Desktop Sidebar */}
        <aside className="sticky top-0 hidden h-screen w-60 shrink-0 flex-col border-r border-black/[0.06] bg-[#F7F7F9]/75 px-3.5 py-5 backdrop-blur-xl dark:border-white/[0.07] dark:bg-[#0D0D0F]/90 lg:flex">
          <button
            type="button"
            onClick={() => selectTab('home')}
            className="mb-7 flex items-center gap-2.5 px-2.5 text-left"
          >
            <BitChordLogo className="h-8 w-8 shrink-0" />
            <span className="font-display text-lg font-extrabold tracking-tight text-black dark:text-white">
              BitChord
            </span>
          </button>

          <nav className="space-y-1">
            {MAIN_TABS.map((tab) => {
              const Icon = tab.icon;
              const isActive = route.kind === 'tab' && activeTab === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => selectTab(tab.id)}
                  className={`flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-sm font-medium transition-colors ${
                    isActive
                      ? 'bg-[#FA233B]/12 text-[#FA233B] dark:bg-[#FA233B]/18'
                      : 'text-[#6E6E73] hover:bg-black/[0.04] hover:text-black dark:text-[#8E8E93] dark:hover:bg-white/[0.06] dark:hover:text-white'
                  }`}
                >
                  <Icon size={18} />
                  <span>{tab.label}</span>
                </button>
              );
            })}
          </nav>

          <div className="mt-7 border-t border-black/[0.06] pt-5 dark:border-white/[0.07]">
            <p className="mb-2 px-3 text-[11px] font-medium text-[#6E6E73] dark:text-[#8E8E93]">
              Tools
            </p>
            <div className="space-y-1">
              {[
                { label: 'Replay', icon: Sparkles, route: { kind: 'replay' as const } },
                { label: 'Equalizer', icon: SlidersHorizontal, route: { kind: 'equalizer' as const } },
                { label: 'Listen Together', icon: Users, route: { kind: 'listen_together' as const } },
                { label: 'Sources', icon: Server, route: { kind: 'sources' as const } },
                { label: 'Settings', icon: Settings, route: { kind: 'settings' as const } },
              ].map((item) => {
                const Icon = item.icon;
                const isActive = route.kind === item.route.kind;
                return (
                  <button
                    key={item.label}
                    type="button"
                    onClick={() => navigate(item.route)}
                    className={`flex w-full items-center gap-3 rounded-xl px-3 py-2 text-sm font-medium transition-colors ${
                      isActive
                        ? 'bg-black/[0.06] text-black dark:bg-white/[0.1] dark:text-white'
                        : 'text-[#6E6E73] hover:bg-black/[0.04] hover:text-black dark:text-[#8E8E93] dark:hover:bg-white/[0.06] dark:hover:text-white'
                    }`}
                  >
                    <Icon size={17} />
                    <span>{item.label}</span>
                  </button>
                );
              })}
            </div>
          </div>
        </aside>

        {/* Main Content Column */}
        <div className="flex min-w-0 flex-1 flex-col">
          {/* Mobile Compact Header */}
          <header className="sticky top-0 z-30 flex h-14 items-center justify-between border-b border-black/[0.05] bg-white/85 px-4 backdrop-blur-xl dark:border-white/[0.06] dark:bg-black/80 lg:hidden">
            <button
              type="button"
              onClick={() => selectTab('home')}
              className="flex items-center gap-2 whitespace-nowrap shrink-0"
            >
              <BitChordLogo className="h-7 w-7" />
              <span className="font-display text-base font-extrabold tracking-tight text-black dark:text-white">
                BitChord
              </span>
            </button>
            <div className="flex items-center gap-1">
              <button
                type="button"
                onClick={() => navigate({ kind: 'replay' })}
                aria-label="Replay"
                className="flex h-10 w-10 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 dark:text-[#8E8E93] dark:hover:bg-white/10"
              >
                <Sparkles size={18} />
              </button>
              <button
                type="button"
                onClick={() => navigate({ kind: 'settings' })}
                aria-label="Settings"
                className="flex h-10 w-10 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 dark:text-[#8E8E93] dark:hover:bg-white/10"
              >
                <Settings size={18} />
              </button>
            </div>
          </header>

          {/* Page Viewport */}
          <main className="mx-auto w-full max-w-6xl flex-1 px-4 pb-44 pt-6 sm:px-8 lg:pb-28 lg:pt-8">
            {renderPage()}
          </main>
        </div>
      </div>

      {/* Floating Bottom MiniPlayer + Mobile Tab Bar */}
      <div className="pointer-events-none fixed inset-x-0 bottom-0 z-40 px-3 pb-3 sm:px-5 sm:pb-4 lg:left-60">
        <div className="pointer-events-auto mx-auto flex max-w-5xl flex-col gap-2.5">
          <MiniPlayer />

          {/* Mobile Liquid Glass Floating Bottom Bar (5 tabs) */}
          <nav className="glass-panel grid grid-cols-5 items-center rounded-full px-2 py-1.5 lg:hidden">
            {MAIN_TABS.map((tab) => {
              const Icon = tab.icon;
              const isActive = route.kind === 'tab' && activeTab === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => selectTab(tab.id)}
                  className={`flex min-h-[44px] flex-col items-center justify-center gap-0.5 rounded-full transition-colors ${
                    isActive
                      ? 'bg-black/[0.06] text-[#FA233B] dark:bg-white/[0.12]'
                      : 'text-[#6E6E73] dark:text-[#8E8E93]'
                  }`}
                >
                  <Icon size={19} />
                  <span className="text-[10px] font-medium tracking-tight">{tab.label}</span>
                </button>
              );
            })}
          </nav>
        </div>
      </div>

      {/* Full-Screen Now Playing Sheet */}
      <NowPlayingSheet />

      {/* Transient Notice Toast */}
      {notice && (
        <div className="pointer-events-none fixed left-1/2 top-5 z-[60] -translate-x-1/2 rounded-full border border-white/15 bg-black/85 px-4 py-2 text-xs font-medium text-white shadow-xl backdrop-blur-xl animate-sheet-up">
          {notice}
        </div>
      )}
    </div>
  );
};

export function App() {
  return (
    <PlayerProvider>
      <AppShell />
    </PlayerProvider>
  );
}

export default App;
