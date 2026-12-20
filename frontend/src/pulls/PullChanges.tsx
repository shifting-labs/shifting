/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { Button } from '@shifting/ui/slate';
import { useHostingPresentation, usePullRequestBridge } from './PullRequestWorkspace';
import { shortSha } from '@shifting/ui/displayText';
import { Bot, MessageSquare, Check, ChevronDown, ChevronRight, FileDiff, Folder, GitCommitHorizontal, PanelLeft } from 'lucide-react';
import { Fragment, useEffect, useId, useMemo, useReducer, useRef, useState, type CSSProperties, type KeyboardEvent as ReactKeyboardEvent, type MouseEvent as ReactMouseEvent, type ReactNode, type RefObject } from 'react';
import { createPortal } from 'react-dom';
import Avatar from '../Avatar';
import CopyLinkButton from '@shifting/ui/CopyLinkButton';
import { hunkScope, lineCommentBlocker, parseUnifiedDiff, type DiffRow } from '../diffParse';
import { pullRequestAttentionKey } from '../home/attention';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { relativeTime } from '@shifting/ui/relativeTime';
import type {
  Bridge,
  DiffCommitDto,
  DiffFileContentDto,
  DiffFileDto,
  InlineReviewCommentDto,
  PullRequestDetailDto,
  PullRequestDto,
  PullRequestRoute,
  PullRequestViewer,
} from '../types';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { useResizablePane } from '../useResizablePane';
import { useAsyncAction } from '../useAsyncAction';
import type { ReviewNavigationTarget } from './agent-review/AgentReviewTab';
import { findingLines, type AgentReviewDto, type ReviewDraftDto, type ReviewDraftItemDto, type ReviewFindingDto, type ReviewSide } from './agent-review/contracts';
import { findingInResults } from './agent-review/model';
import ReviewFindingCard from './agent-review/ReviewFindingCard';
import { useFindingActions } from './agent-review/useFindingActions';
import BetterWordsButton from './BetterWordsButton';
import CodeExcerpt, { codeLanguage, SourceCode, type ReviewCommentLine } from './CodeExcerpt';
import { buildFileTree, type FileTreeItem } from './fileTree';
import { inlineReviewComment, NO_RANGE_SELECTION, rangeHeading, rangeSelectionReducer } from './lineRangeSelection';
import LocalReviewThreadCard, { localReviewMatchesRevision } from './local-review/LocalReviewThreadCard';
import type { LocalReviewThreadDto, LocalReviewThreads } from './local-review/types';
import MarkdownBody, { type SuggestionBase } from './MarkdownBody';
import MarkdownEditor from './MarkdownEditor';
import { ReviewThread, threadCommentedLines } from './PullOverview';
import { useViewer } from './useViewer';
import type { PullDetailUpdater } from './pullDetail';
import { errorMessage } from '../errorMessage';
import { ReviewThreadCard, ReviewThreadCodeTitle, ReviewThreadMessage } from './ReviewThreadCard';
import { usePendingCommentEditor, type PendingReviewCommentChange } from './ReviewDrafts';
import { captureReviewCodeLines, reviewCommentDiffLines, useReviewCommentDiff, type ReviewCommentDiff } from './reviewCommentDiff';
import { MAXIMUM_EXCERPT, pullRef, usePointTarget } from '../assistant/pointTargets';

export type CommitRange = { start: number; end: number } | null;

export type DiffAgentComment = {
  comment: InlineReviewCommentDto;
  baseSha: string | null;
  code: string;
};

/**
 * The Agent review findings projected onto this diff.
 *
 * <p>A finding renders beside matching code, or below its file with its saved excerpt when the code
 * changed: one finding ID and one discussion, shown in two places. Placement does not reassess it.
 */
export type AgentReviewProjection = {
  review: AgentReviewDto;
  viewer: PullRequestViewer | null;
  headSha?: string;
  /** The range Agent review asked to show; a new token re-scrolls even to the same lines. */
  navigation: ReviewNavigationTarget | null;
  onReviewChange: (review: AgentReviewDto) => void;
  onOpenInReview: (findingId: string) => void;
};

const SINGLE_FILE_MODE_THRESHOLD = 20;
const MULTI_FILE_LINE_LIMIT = 1000;
const MULTI_FILE_CHARACTER_LIMIT = 128_000;

function usesSingleFileMode(files: DiffFileDto[]): boolean {
  if (files.length > SINGLE_FILE_MODE_THRESHOLD) return true;
  let lines = 0;
  let characters = 0;
  for (const file of files) {
    const patch = file.patch ?? '';
    characters += patch.length;
    if (characters > MULTI_FILE_CHARACTER_LIMIT) return true;
    // Count without parsing closed files or allocating a second copy of every patch line.
    for (let index = 0; index < patch.length; index++) {
      if (patch.charCodeAt(index) === 10 && ++lines > MULTI_FILE_LINE_LIMIT) return true;
    }
  }
  return false;
}

export type ReviewThreads = {
  activities: PullRequestDetailDto['recentActivity'];
  pr: PullRequestDto;
  workspaceId?: string;
  unavailable: boolean;
  onRefresh: () => Promise<void>;
  onDetailUpdate: PullDetailUpdater;
};

type PullChangesProps = Omit<DiffViewerProps, 'review' | 'loadFileContent'> & ReviewOptions & {
  commits: DiffCommitDto[];
  commitRange: CommitRange;
  loading: boolean;
  reviewThreads: ReviewThreads;
  onCommitRangeChange: (range: CommitRange) => void;
};

type ReviewOptions = {
  repo: string;
  number: number;
  workspaceId?: string;
  canReview: boolean;
  reviewDraft?: ReviewDraftDto | null;
  pendingComments: InlineReviewCommentDto[];
  onPendingCommentsChange: PendingReviewCommentChange;
  onDetailChange: (detail: PullRequestDetailDto) => void;
};

/** Changes and Tears of time share the same remote thread source and refresh actions. */
export function pullReviewThreads(pr: PullRequestDto, detail: PullRequestDetailDto, workspaceId: string | undefined,
  onRefresh: ReviewThreads['onRefresh'], onDetailUpdate: PullDetailUpdater): ReviewThreads {
  return { activities: detail.recentActivity, pr, workspaceId,
    unavailable: detail.unavailableSections.includes('reviewThreads'), onRefresh, onDetailUpdate };
}

export type DiffViewerProps = {
  files: DiffFileDto[];
  commits?: DiffCommitDto[];
  commitRange?: CommitRange;
  loading?: boolean;
  toolbarTarget?: HTMLElement | null;
  toolbarStart?: ReactNode;
  toolbarVisible?: boolean;
  defaultTreeOpen?: boolean;
  onCommitRangeChange?: (range: CommitRange) => void;
  review?: ReviewOptions;
  reviewThreads?: ReviewThreads;
  agentReview?: AgentReviewProjection;
  localReview?: LocalReviewThreads;
  onAskAgent?: (comment: DiffAgentComment) => Promise<void>;
  onAskAgentDisabled?: string | null;
  loadFileContent?: (
    path: string,
    baseSha?: string,
    headSha?: string,
  ) => Promise<DiffFileContentDto>;
};

export default function PullChanges({
  repo,
  number,
  workspaceId,
  canReview,
  reviewDraft,
  pendingComments,
  onPendingCommentsChange,
  onDetailChange,
  ...diff
}: PullChangesProps) {
  const bridge = usePullRequestBridge();
  return (
    <DiffViewer
      {...diff}
      review={{
        repo,
        number,
        workspaceId,
        canReview,
        reviewDraft,
        pendingComments,
        onPendingCommentsChange,
        onDetailChange,
      }}
      loadFileContent={(path, baseSha, headSha) =>
        bridge.refreshPrDiffFileContent(repo, number, path, baseSha, headSha)}
    />
  );
}

export function DiffViewer({
  files,
  commits = [],
  commitRange = null,
  loading = false,
  toolbarTarget,
  toolbarStart,
  toolbarVisible = true,
  defaultTreeOpen = false,
  onCommitRangeChange,
  review,
  reviewThreads,
  agentReview,
  localReview,
  onAskAgent,
  onAskAgentDisabled,
  loadFileContent,
}: DiffViewerProps) {
  const viewer = useViewer(Boolean(review?.canReview || review?.pendingComments.length || reviewThreads));
  const [treeOpenByMode, setTreeOpenByMode] = useState<{ compact?: boolean; expanded?: boolean }>({});
  const treeMode = defaultTreeOpen ? 'expanded' : 'compact';
  const treeOpen = treeOpenByMode[treeMode] ?? defaultTreeOpen;
  const [selected, setSelected] = useState<string | null>(files[0]?.filename ?? null);
  const [closed, setClosed] = useState<ReadonlySet<string>>(new Set());
  const [allFilesOpen, setAllFilesOpen] = useState(false);
  const scrollRef = useRef<HTMLDivElement>(null);
  const fileTreeId = useId();
  const filePane = useResizablePane(260, 160, 480);
  const treeItems = useMemo(() => buildFileTree(files, file => file.filename), [files]);
  const singleFileMode = useMemo(() => usesSingleFileMode(files), [files]);
  const totals = useMemo(() => files.reduce((sum, file) => ({
    additions: sum.additions + file.additions,
    deletions: sum.deletions + file.deletions,
  }), { additions: 0, deletions: 0 }), [files]);
  const baseSha = commitRange === null ? undefined : commits[commitRange.start]?.parentSha ?? undefined;
  const headSha = commitRange === null
    ? commits[commits.length - 1]?.sha
    : commits[commitRange.end]?.sha;
  const selectedCommit = commitRange !== null && commitRange.start === commitRange.end
    ? commits[commitRange.start] : undefined;
  const selectedMessage = selectedCommit ? splitCommitMessage(selectedCommit.message) : null;
  const isFileOpen = (filename: string) =>
    !closed.has(filename) && (allFilesOpen || !singleFileMode || selected === filename);
  const everyFileOpen = files.length > 0 && files.every(file => isFileOpen(file.filename));
  const visibleFiles = new Set(files.filter(file => isFileOpen(file.filename)).map(file => file.filename));
  const filePaths = new Set(files.map(file => file.filename));
  const visibleReplyTargets = new Set(reviewThreads?.activities.flatMap(activity => {
    if (activity.eventType !== 'review_thread') return [];
    const { path, comments } = activity.payload;
    if (path !== null && filePaths.has(path) && !visibleFiles.has(path)) return [];
    const root = comments.find(comment => comment.inReplyToId === null) ?? comments[0];
    return root?.remoteId == null ? [] : [root.remoteId];
  }));
  const pendingOutsideFiles = review?.reviewDraft?.items.filter(item => item.replyToCommentId != null
    ? item.publication !== null || !visibleReplyTargets.has(item.replyToCommentId)
    : !visibleFiles.has(item.path)) ?? [];

  useEffect(() => {
    if (files.length === 0) setSelected(null);
    else if (!files.some(file => file.filename === selected)) setSelected(files[0].filename);
  }, [files, selected]);

  useEffect(() => {
    setClosed(new Set());
    setAllFilesOpen(false);
  }, [files]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: 0 });
  }, [baseSha, headSha]);

  const requestedNavigation = agentReview?.navigation ?? null;
  const findings = agentReview?.review.findings.filter(finding =>
    findingInResults(agentReview.review, finding) && finding.state !== 'WITHDRAWN' && finding.path !== null) ?? [];
  const navigationFinding = findings.find(finding => finding.id === requestedNavigation?.findingId);
  const navigationPath = navigationFinding?.path ?? null;
  const navigation = navigationPath !== null && commitRange === null && !loading ? requestedNavigation : null;
  const displayedAgentReview = agentReview === undefined ? undefined : { ...agentReview, navigation };
  // Open the file first, so a single-file view mounts the inline card or its file-end fallback.
  useEffect(() => {
    if (navigation === null || navigationPath === null) return;
    if (files.some(file => file.filename === navigationPath)) setSelected(navigationPath);
    setClosed(previous => reopened(previous, navigationPath));
    const scroll = () => {
      const container = scrollRef.current;
      const target = container?.querySelector(`[data-finding-id="${CSS.escape(navigation.findingId)}"]`);
      if (!container || !target) return;
      const disclosure = target.querySelector('details');
      if (disclosure) disclosure.open = true;
      const top = target.getBoundingClientRect().top - container.getBoundingClientRect().top
        + container.scrollTop - 96;
      container.scrollTo({ top: Math.max(0, top), behavior: 'smooth' });
    };
    // Two frames: the first mounts the file the click may just have opened, the second measures it.
    requestAnimationFrame(() => requestAnimationFrame(scroll));
  }, [files, navigation, navigationPath]);

  const pick = (filename: string) => {
    setSelected(filename);
    setClosed(previous => reopened(previous, filename));
    const scrollToFile = () => {
      const container = scrollRef.current;
      const card = container?.querySelector(`[data-file-card="${CSS.escape(filename)}"]`);
      if (!container || !card) return;
      const top = card.getBoundingClientRect().top - container.getBoundingClientRect().top
        + container.scrollTop - 12;
      container.scrollTo({ top: Math.max(0, top), behavior: 'instant' });
    };
    if (singleFileMode) requestAnimationFrame(scrollToFile);
    else scrollToFile();
  };

  const toggle = (filename: string) => {
    setClosed(previous => {
      const next = new Set(previous);
      const open = !previous.has(filename)
        && (allFilesOpen || !singleFileMode || selected === filename);
      if (open) next.add(filename);
      else next.delete(filename);
      return next;
    });
    setSelected(filename);
  };

  const toolbar = toolbarVisible ? (
    <div className="pull-changes__toolbar">
      <button
        type="button"
        className={`pull-changes__files-toggle${treeOpen ? ' is-active' : ''}`}
        onClick={() => setTreeOpenByMode(previous => ({ ...previous, [treeMode]: !treeOpen }))}
        aria-expanded={treeOpen}
        aria-controls={fileTreeId}
        title={`${treeOpen ? 'Hide' : 'Show'} changed files`}
      >
        <PanelLeft size={14} aria-hidden="true" />
        <span>{files.length} changed {files.length === 1 ? 'file' : 'files'}</span>
      </button>
      {files.length > 0 && (
        <button
          type="button"
          className="pull-changes__bulk-toggle"
          onClick={() => {
            setAllFilesOpen(!everyFileOpen);
            setClosed(everyFileOpen
              ? new Set(files.map(file => file.filename))
              : new Set());
          }}
          aria-label={`${everyFileOpen ? 'Collapse' : 'Expand'} all file diffs`}
          title={`${everyFileOpen ? 'Collapse' : 'Expand'} all file diffs`}
        >
          {everyFileOpen ? 'Collapse all' : 'Expand all'}
        </button>
      )}
      {toolbarStart}
      {onCommitRangeChange && (
        <CommitPicker commits={commits} range={commitRange} onChange={onCommitRangeChange} />
      )}
      <span className="pull-changes__totals">
        <span>+{totals.additions}</span>
        <span>−{totals.deletions}</span>
      </span>
    </div>
  ) : null;

  return (
    <div className="pull-changes">
      {toolbarTarget && toolbar ? createPortal(toolbar, toolbarTarget) : toolbar}
      <div className="pull-changes__panes">
        {treeOpen && <>
          <nav
            id={fileTreeId}
            className="pull-file-tree"
            aria-label="Changed files"
            style={{ width: filePane.width, flexBasis: filePane.width }}
          >
            <FileTreeItems items={treeItems} selected={selected} onPick={pick} />
          </nav>
          <div
            className={`pull-file-tree__resize${filePane.resizing ? ' is-resizing' : ''}`}
            role="separator"
            aria-label="Resize changed files"
            aria-orientation="vertical"
            title="Drag to resize"
            onMouseDown={filePane.startResize}
          />
        </>}
        <div className="pull-changes__scroll" ref={scrollRef}>
          {selectedCommit && selectedMessage && <article className="pull-commit-message" aria-label="Selected commit message">
            <div className="pull-commit-message__body">
              <h3>{selectedMessage.subject}</h3>
              {selectedMessage.body !== '' && <pre>{selectedMessage.body}</pre>}
            </div>
            <footer>
              <Avatar login={selectedCommit.author ?? ''} size={20} />
              <span><strong>{selectedCommit.author || 'Unknown author'}</strong> authored
                {selectedCommit.authoredAt && <> <time dateTime={selectedCommit.authoredAt} title={new Date(selectedCommit.authoredAt).toLocaleString()}>
                  {relativeTime(selectedCommit.authoredAt, { style: 'long' })}
                </time></>}
              </span>
            </footer>
          </article>}
          {loading && <div className="pull-changes__loading">Loading selected commits…</div>}
          {reviewThreads?.unavailable && <p className="pull-diff-file__content-error" role="alert">
            Review comments could not be loaded. Refresh the pull request to try again.
          </p>}
          {!loading && files.length === 0 && <div className="hp-empty">No changed files reported.</div>}
          {files.map(file => (
            <DiffFileCard
              key={`${file.filename}:${baseSha ?? 'base'}:${headSha ?? 'head'}`}
              file={file}
              baseSha={baseSha}
              headSha={headSha}
              review={review}
              reviewThreads={reviewThreads}
              agentReview={displayedAgentReview}
              localReview={localReview}
              onAskAgent={onAskAgent}
              onAskAgentDisabled={onAskAgentDisabled}
              fullDiff={commitRange === null}
              viewer={viewer}
              loadFileContent={loadFileContent}
              open={isFileOpen(file.filename)}
              onToggle={() => toggle(file.filename)}
            />
          ))}
          {displayedAgentReview && <UnplacedAgentFindings agentReview={displayedAgentReview}
            findings={findings.filter(finding => !files.some(file => file.filename === finding.path))}
            label="Review findings on files outside this diff" />}
          {reviewThreads && <UnplacedReviewThreads
            reviewThreads={reviewThreads}
            pendingReview={review === undefined ? undefined : { target: review, comments: review.pendingComments, onChange: review.onPendingCommentsChange }}
            viewerLogin={viewer?.login}
            activities={reviewThreads.activities.filter(activity => activity.eventType === 'review_thread'
              && !files.some(file => file.filename === activity.payload.path))}
            label="Review comments on files outside this diff"
          />}
          {localReview && <UnplacedLocalReviewThreads localReview={localReview}
            threads={localReview.threads.filter(thread => thread.learningAnchor == null && !files.some(file => file.filename === thread.path))}
            baseSha={baseSha} headSha={headSha} />}
          {review !== undefined && <PendingReviewCards items={pendingOutsideFiles} repository={review.repo} viewer={viewer}
            diff={{ files, headSha: headSha ?? null }} onChange={review.onPendingCommentsChange} />}
        </div>
      </div>
    </div>
  );
}

function FileTreeItems({ items, selected, onPick, depth = 0 }: {
  items: FileTreeItem<DiffFileDto>[];
  selected: string | null;
  onPick: (filename: string) => void;
  depth?: number;
}) {
  const branchStyle = depth === 0
    ? undefined
    : { '--tree-line-left': `${13 + (depth - 1) * 18}px` } as CSSProperties;
  const rowStyle = { paddingLeft: 7 + depth * 18 };

  return (
    <ul className={`pull-file-tree__list${depth > 0 ? ' is-branch' : ''}`} style={branchStyle}>
      {items.map(item => item.kind === 'directory' ? (
        <li className="pull-file-tree__folder" key={`directory:${item.path}`}>
          <details open>
            <summary title={item.path} aria-label={item.path} style={rowStyle}>
              <ChevronRight className="pull-file-tree__chevron" size={12} aria-hidden="true" />
              <Folder className="pull-file-tree__folder-icon" size={16} aria-hidden="true" />
              <span className="pull-file-tree__label">{item.name}</span>
            </summary>
            <FileTreeItems items={item.children} selected={selected} onPick={onPick} depth={depth + 1} />
          </details>
        </li>
      ) : (
        <li key={`file:${item.path}`}>
          <button
            type="button"
            className={`pull-file-tree__file${selected === item.path ? ' is-active' : ''}`}
            aria-current={selected === item.path ? 'true' : undefined}
            aria-label={`${item.path}, ${fileStatusBadge(item.entry.status).title}`}
            onClick={() => onPick(item.path)}
            onMouseEnter={event => {
              const label = event.currentTarget.querySelector<HTMLElement>('.pull-file-tree__label');
              const title = filenameTooltip(item.name, label?.scrollWidth ?? 0, label?.clientWidth ?? 0);
              if (title === undefined) event.currentTarget.removeAttribute('title');
              else event.currentTarget.title = title;
            }}
            onMouseLeave={event => event.currentTarget.removeAttribute('title')}
            style={rowStyle}
          >
            <span className="pull-file-tree__spacer" aria-hidden="true" />
            <FileDiff className={`pull-file-tree__file-icon is-${fileStatusBadge(item.entry.status).kind}`} size={16} aria-hidden="true" />
            <span className="pull-file-tree__label">{item.name}</span>
          </button>
        </li>
      ))}
    </ul>
  );
}

export function filenameTooltip(filename: string, contentWidth: number, visibleWidth: number): string | undefined {
  return contentWidth > visibleWidth ? filename : undefined;
}

function reopened(closed: ReadonlySet<string>, filename: string): ReadonlySet<string> {
  if (!closed.has(filename)) return closed;
  const next = new Set(closed);
  next.delete(filename);
  return next;
}

function splitCommitMessage(message: string | null): { subject: string; body: string } {
  const [firstLine = '', ...rest] = (message ?? '').split(/\r?\n/);
  // Drop Git's subject separator while preserving the body's indentation and blank lines.
  return { subject: firstLine.trim() || 'Untitled commit', body: rest.join('\n').replace(/^\s*\n/, '').trimEnd() };
}

export function CommitPicker({ commits, range, onChange }: {
  commits: DiffCommitDto[];
  range: CommitRange;
  onChange: (range: CommitRange) => void;
}) {
  const [pickerOpen, setPickerOpen] = useState(false);
  const [draftRange, setDraftRange] = useState<CommitRange>(range);
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(() => new Set());

  useEffect(() => setDraftRange(range), [commits, range]);

  const pickerRef = usePopoverDismiss<HTMLDetailsElement>(event => {
    if (pickerRef.current) pickerRef.current.open = false;
    if (event.type === 'keydown') pickerRef.current?.querySelector<HTMLElement>('summary')?.focus();
  }, false, pickerOpen);
  const closePicker = () => {
    if (!pickerRef.current) return;
    pickerRef.current.open = false;
    pickerRef.current.querySelector<HTMLElement>('summary')?.focus();
  };

  if (commits.length === 0) return null;
  const selectedCount = range === null ? commits.length : range.end - range.start + 1;

  return (
    <details className="pull-commit-picker" ref={pickerRef}
      onToggle={event => {
        setPickerOpen(event.currentTarget.open);
        if (event.currentTarget.open) setDraftRange(range);
        else setExpanded(new Set());
      }}>
      <summary aria-label={`Choose commits, ${selectedCount} selected`} aria-description={range === null ? undefined : `${commits.length} commits in total`}>
        <GitCommitHorizontal size={16} aria-hidden="true" />
        <span>Commits</span>
        <span>{range === null ? selectedCount : `${selectedCount} of ${commits.length}`}</span>
        <ChevronDown size={14} aria-hidden="true" />
      </summary>
      <div className="pull-commit-picker__menu">
        <button
          type="button"
          className="pull-commit-picker__all"
          aria-pressed={draftRange === null}
          onClick={() => setDraftRange(null)}
        >
          <span className="pull-commit-picker__check" aria-hidden="true">
            {draftRange === null && <Check size={16} aria-hidden="true" />}
          </span>
          <span>All commits</span>
          <span>{commits.length} {commits.length === 1 ? 'commit' : 'commits'}</span>
        </button>
        <div className="pull-commit-picker__divider" />
        <div className="pull-commit-picker__list" role="group"
          aria-label="Select a consecutive commit range; commits between selected endpoints are included">
          {commits.map((commit, index) => {
            const selected = draftRange !== null && index >= draftRange.start && index <= draftRange.end;
            const { subject, body } = splitCommitMessage(commit.message);
            const open = body !== '' && expanded.has(commit.sha);
            const age = relativeTime(commit.authoredAt);
            return (
              <Fragment key={commit.sha}>
                <label className={`pull-commit-picker__row${selected ? ' is-selected' : ''}${open ? ' is-expanded' : ''}`}
                  title={subject}>
                  <input
                    type="checkbox"
                    checked={selected}
                    aria-label={`${selected ? 'Deselect' : 'Select'} ${shortSha(commit.sha)}: ${subject}`}
                    onChange={() => setDraftRange(current => nextCommitRange(current, index, commits.length))}
                  />
                  {/* A nested button is the click target, so the label never forwards its click to the checkbox. */}
                  {body === '' ? <span aria-hidden="true" /> : (
                    <button
                      type="button"
                      className="pull-commit-picker__disclosure"
                      aria-expanded={open}
                      aria-label={open ? 'Hide message' : 'Show message'}
                      onClick={() => setExpanded(current => {
                        const next = new Set(current);
                        if (!next.delete(commit.sha)) next.add(commit.sha);
                        return next;
                      })}
                    >
                      <ChevronRight size={14} aria-hidden="true" />
                    </button>
                  )}
                  <code>{shortSha(commit.sha)}</code>
                  <span>{subject}</span>
                  {commit.authoredAt && <time dateTime={commit.authoredAt}>{age}</time>}
                </label>
                {open && <pre className="pull-commit-picker__body">{body}</pre>}
              </Fragment>
            );
          })}
        </div>
        <div className="pull-commit-picker__actions">
          <button type="button" onClick={closePicker}>Cancel</button>
          <button type="button" className="is-primary" onClick={() => {
            if (draftRange?.start !== range?.start || draftRange?.end !== range?.end) onChange(draftRange);
            closePicker();
          }}>Save</button>
        </div>
      </div>
    </details>
  );
}

export function nextCommitRange(range: CommitRange, index: number, commitCount: number): CommitRange {
  if (!Number.isInteger(index) || index < 0 || index >= commitCount) return range;
  if (range === null) return { start: index, end: index };
  if (index < range.start) return { start: index, end: range.end };
  if (index > range.end) return { start: range.start, end: index };
  if (range.start === range.end) return null;
  if (index === range.start) return { start: range.start + 1, end: range.end };
  if (index === range.end) return { start: range.start, end: range.end - 1 };
  // Clearing an interior commit trims the nearer side because the diff API cannot represent a gap.
  return index - range.start <= range.end - index
    ? { start: index + 1, end: range.end }
    : { start: range.start, end: index - 1 };
}

/** Read excerpts from the patch first, then from the loaded file on the same side. */
export function patchLineReader(hunks: Array<{ rows: DiffRow[] }>, oldLines: string[], newLines: string[]) {
  const bySide: Partial<Record<ReviewSide, Map<number, string>>> = {};
  return (side: ReviewSide, start: number, end: number): string[] | null => {
    let rows = bySide[side];
    if (!rows) {
      // Most files have no quoted ranges, so only index a side once someone reads it.
      rows = new Map<number, string>();
      for (const hunk of hunks) {
        for (const row of hunk.rows) {
          const line = side === 'LEFT' ? row.oldLine : row.newLine;
          if (line !== null) rows.set(line, row.content);
        }
      }
      bySide[side] = rows;
    }
    const source = side === 'LEFT' ? oldLines : newLines;
    const lines: string[] = [];
    for (let line = start; line <= end; line++) {
      const text = rows.get(line) ?? source[line - 1];
      if (text === undefined) return null;
      lines.push(text);
    }
    return lines.length > 0 ? lines : null;
  };
}

/** A context row can carry cards from both sides. Keep their original order even when its line numbers differ. */
function indexReviewLines<T>(items: readonly T[], anchor: (item: T) => { side: string | null; line: number | null } | null) {
  if (items.length === 0) return () => NO_CARDS;
  const bySide = { LEFT: new Map<number, number[]>(), RIGHT: new Map<number, number[]>() };
  items.forEach((item, index) => {
    const target = anchor(item);
    if (target === null || target.line === null || (target.side !== 'LEFT' && target.side !== 'RIGHT')) return;
    const rows = bySide[target.side];
    const matches = rows.get(target.line);
    if (matches) matches.push(index);
    else rows.set(target.line, [index]);
  });
  return (oldLine: number | null, newLine: number | null): readonly T[] => {
    const left = oldLine === null ? undefined : bySide.LEFT.get(oldLine);
    const right = newLine === null ? undefined : bySide.RIGHT.get(newLine);
    const indices = left && right ? [...left, ...right].sort((a, b) => a - b) : left ?? right;
    return indices?.map(index => items[index]) ?? NO_CARDS;
  };
}

const NO_CARDS: readonly never[] = [];

/** Both sides advance in line order as the hunks and revealed context render. */
function rangeCursor(ranges: readonly { start: number; end: number }[]) {
  let next = 0;
  let end = -1;
  let previous = -1;
  return (line: number | null) => {
    if (line === null) return false;
    if (line < previous) { next = 0; end = -1; }
    previous = line;
    while (next < ranges.length && ranges[next].start <= line) {
      end = Math.max(end, ranges[next].end);
      next++;
    }
    return line <= end;
  };
}

const CONTEXT_LINES_PER_EXPAND = 30;

/**
 * Lines shown at the top and bottom of a hidden gap. Each expansion reveals at most 30 more beside the
 * neighboring hunks, so the expander stays over the lines that are still hidden.
 */
function revealedGap(hidden: number, expansions: number, edge: 'leading' | 'between' | 'trailing'): { top: number; bottom: number } {
  const shown = Math.min(hidden, expansions * CONTEXT_LINES_PER_EXPAND);
  const top = edge === 'leading' ? 0 : edge === 'trailing' ? shown : Math.ceil(shown / 2);
  return { top, bottom: shown - top };
}

export type ReviewLineComposerProps = {
  heading: string;
  viewer?: PullRequestViewer | null;
  review?: { repo: string; workspaceId?: string };
  canReview: boolean;
  /** Why Add to review and Post now are unavailable on this range, given instead of letting the provider refuse it. */
  reviewDisabledReason?: string | null;
  body: string;
  onBodyChange: (body: string) => void;
  preview: boolean;
  onPreviewChange: (preview: boolean) => void;
  error: string | null;
  onError: (error: string | null) => void;
  bodyRef: RefObject<HTMLTextAreaElement | null>;
  suggestion?: SuggestionBase;
  submitting: boolean;
  posting: boolean;
  askAgent?: { sending: boolean; disabledReason?: string | null; onSend: () => void };
  onCancel: () => void;
  onAddPending: () => void | Promise<void>;
  onPostNow: () => void;
};

/** The line review-comment card; its state is owned by the caller so a host can keep a half-written comment. */
export function ReviewLineComposer({
  heading,
  viewer,
  review,
  canReview,
  reviewDisabledReason = null,
  body,
  onBodyChange,
  preview,
  onPreviewChange,
  error: parentError,
  onError,
  bodyRef,
  suggestion,
  submitting: parentSubmitting,
  posting,
  askAgent,
  onCancel,
  onAddPending,
  onPostNow,
}: ReviewLineComposerProps) {
  const staging = useAsyncAction();
  const submitting = parentSubmitting || staging.busy;
  const error = parentError ?? staging.error;
  if (askAgent?.sending) return <p className="pr-local-review__note" role="status">Sending…</p>;

  return (
    <MarkdownEditor
      value={body}
      onChange={onBodyChange}
      ariaLabel={heading}
      placeholder={canReview ? 'Leave a review comment…' : 'Ask about this implementation…'}
      repository={review?.repo}
      suggestion={suggestion}
      canSuggest
      preview={preview}
      onPreviewChange={onPreviewChange}
      textareaRef={bodyRef}
      header={<header className="pull-diff-review__header">
        <Avatar login={viewer?.login ?? ''} avatarUrl={viewer?.avatarUrl} size={22}
          allowGitHubFallback={false} />
        <strong>{heading}</strong>
      </header>}
      isPrivate={askAgent !== undefined && !canReview}
      statusMessage={[askAgent?.disabledReason, canReview ? reviewDisabledReason : null].filter(Boolean).join(' ')}
      error={error}
      busy={submitting}
      autoFocus
      onSubmit={() => {
        if (!body.trim()) return;
        if (canReview) {
          if (reviewDisabledReason === null) onPostNow();
        }
        else if (askAgent && !askAgent.disabledReason) askAgent.onSend();
      }}
      // Escape must not throw away a half-written comment.
      onCancel={() => { if (!body.trim()) onCancel(); }}>
      {canReview
        ? <Button size="sm" type="button" disabled={!body.trim() || submitting || reviewDisabledReason !== null} aria-keyshortcuts="Meta+Enter Control+Enter"
          title={reviewDisabledReason ?? 'Publish this comment immediately (⌘Enter)'} onClick={onPostNow}><MessageSquare aria-hidden="true" />{posting ? 'Posting…' : 'Post now'}</Button>
        : askAgent && <Button size="sm" type="button" disabled={!body.trim() || submitting || Boolean(askAgent.disabledReason)} aria-keyshortcuts="Meta+Enter Control+Enter"
          title={askAgent.disabledReason ?? 'Ask the agent privately (⌘Enter)'} onClick={askAgent.onSend}><Bot aria-hidden="true" />Send to agent</Button>}
      {canReview && <Button variant="ghost" size="sm" type="button" disabled={!body.trim() || submitting || reviewDisabledReason !== null} title={reviewDisabledReason ?? undefined}
        onClick={() => { void staging.run(async () => { await onAddPending(); }); }}><FileDiff aria-hidden="true" />Add to review</Button>}
      {canReview && askAgent && <Button variant="ghost" size="sm" type="button" disabled={!body.trim() || submitting || Boolean(askAgent.disabledReason)}
        title={askAgent.disabledReason ?? 'Ask the agent privately'} onClick={askAgent.onSend}><Bot aria-hidden="true" />Send to agent</Button>}
      <Button variant="ghost" size="sm" type="button" disabled={submitting} onClick={onCancel}>Cancel</Button>
      {review && <BetterWordsButton text={body} textareaRef={bodyRef} repository={review.repo}
        workspaceId={review.workspaceId}
        disabled={preview || submitting}
        onError={failure => onError(failure === null ? null : errorMessage(failure))} />}
    </MarkdownEditor>
  );
}

function DiffFileCard({
  file,
  baseSha,
  headSha,
  review,
  reviewThreads,
  agentReview,
  localReview,
  onAskAgent,
  onAskAgentDisabled,
  fullDiff,
  viewer,
  loadFileContent,
  open,
  onToggle,
}: {
  file: DiffFileDto;
  baseSha?: string;
  headSha?: string;
  review?: ReviewOptions;
  reviewThreads?: ReviewThreads;
  agentReview?: AgentReviewProjection;
  localReview?: LocalReviewThreads;
  onAskAgent?: DiffViewerProps['onAskAgent'];
  onAskAgentDisabled?: string | null;
  fullDiff: boolean;
  viewer?: PullRequestViewer | null;
  loadFileContent?: DiffViewerProps['loadFileContent'];
  open: boolean;
  onToggle: () => void;
}) {
  const bridge = usePullRequestBridge();
  // A provider without multi-line review comments selects one line at a time.
  const multiLine = useHostingPresentation().capabilities?.multiLineComments !== false;
  const hunks = useMemo(() => open ? parseUnifiedDiff(file.patch) : [], [file.patch, open]);
  const blocks = changeBlocks(file.additions, file.deletions);
  const filenameStart = file.filename.lastIndexOf('/') + 1;
  const directory = file.filename.slice(0, filenameStart);
  const filename = file.filename.slice(filenameStart);
  const language = codeLanguage(file.filename);
  const [content, setContent] = useState<DiffFileContentDto | null>(null);
  const [contentLoading, setContentLoading] = useState(false);
  const [contentError, setContentError] = useState<string | null>(null);
  const [expansions, setExpansions] = useState<ReadonlyMap<string, number>>(new Map());
  const [range, dispatchRange] = useReducer(rangeSelectionReducer, NO_RANGE_SELECTION);
  const selection = range.selection;
  const selectingRange = range.anchor !== null;
  // The press can collapse the composer above it, moving rows under a still pointer; only real movement drags.
  const pressPoint = useRef<{ x: number; y: number } | null>(null);
  const dragOverRow = (oldLine: number | null, newLine: number | null, row: number) => (event: ReactMouseEvent) => {
    if (!multiLine) return;
    const press = pressPoint.current;
    if (press !== null && Math.hypot(event.clientX - press.x, event.clientY - press.y) <= 3) return;
    pressPoint.current = null;
    dispatchRange({ type: 'drag', oldLine, newLine, row });
  };
  const [reviewBody, setReviewBody] = useState('');
  const [reviewError, setReviewError] = useState<string | null>(null);
  const [preview, setPreview] = useState(false);
  const bodyRef = useRef<HTMLTextAreaElement>(null);
  const [posting, setPosting] = useState(false);
  const [sendingToAgent, setSendingToAgent] = useState(false);
  const submissionInFlight = useRef(false);
  // Made on the first Post now and kept until the box closes, so a retry is never a second comment.
  const commentKey = useRef<string | null>(null);
  const submitting = posting || sendingToAgent;
  const pendingEditor = usePendingCommentEditor('diff:pendingEdit');
  const oldLines = useMemo(() => sourceLines(content?.oldContent), [content?.oldContent]);
  const newLines = useMemo(() => sourceLines(content?.newContent), [content?.newContent]);
  const sideLines = useMemo(() => patchLineReader(hunks, oldLines, newLines), [hunks, oldLines, newLines]);
  // The bar can point at the file, and at lines picked in it; both belong to the pull request, and carry the code as the page shows it.
  const head = useRef<HTMLDivElement>(null);
  const picked = useRef<HTMLTableRowElement>(null);
  const pull = review === undefined ? null : pullRef(review.repo, review.number);
  usePointTarget(head, pull === null ? null : { kind: 'file', ref: pull, label: filename, excerpt: file.patch?.slice(0, MAXIMUM_EXCERPT) });
  const pickedLines = pull === null || selection === null || selectingRange ? null : sideLines(selection.side, selection.start, selection.end);
  usePointTarget(picked, pull === null || selection === null || selectingRange ? null : { kind: 'lines', ref: pull,
    label: `${filename} · ${selection.start === selection.end ? `line ${selection.start}` : `lines ${selection.start}–${selection.end}`}`,
    excerpt: pickedLines?.map((line, index) => `${selection.start + index} ${line}`).join('\n').slice(0, MAXIMUM_EXCERPT) });
  const canReview = review?.canReview ?? false;
  const canComment = canReview || onAskAgent !== undefined;
  // Build the lookups once per render: a saved draft can update an existing thread list in place.
  const commentsAt = indexReviewLines(open ? review?.pendingComments ?? [] : [], comment => {
    if (comment.replyToCommentId != null || comment.path !== file.filename
      || (headSha !== undefined && comment.commitId !== null && comment.commitId !== headSha)) return null;
    // A different comparison can keep the head but change the old side of the diff.
    if (comment.side === 'LEFT' && comment.codeLines?.length) {
      const old = sideLines('LEFT', comment.startLine ?? comment.line, comment.line);
      if (!comment.codeLines.every((line, index) => line.text === old?.[index])) return null;
    }
    return comment;
  });
  const reviewResult = agentReview?.review;
  const findingHeadSha = agentReview?.headSha ?? headSha;
  const fileThreads = open ? reviewThreads?.activities.filter(activity =>
    activity.eventType === 'review_thread' && activity.payload.path === file.filename) ?? [] : [];
  // A selected commit range can use a remote thread only while the quoted lines still match.
  const anchoredThreads = fullDiff ? fileThreads : fileThreads.filter(activity => {
    const { line, side, startLine } = activity.payload;
    const quoted = threadCommentedLines(activity.payload).map(value => value.text).join('\n');
    return line !== null && quoted !== ''
      && sideLines(side === 'LEFT' ? 'LEFT' : 'RIGHT', startLine ?? line, line)?.join('\n') === quoted;
  });
  const fileLocalThreads = open ? localReview?.threads.filter(thread => thread.path === file.filename) ?? [] : [];
  const anchoredLocalThreads = fileLocalThreads.filter(thread => localReviewMatchesRevision(thread, baseSha, headSha)
    && sideLines(thread.side, thread.startLine ?? thread.line, thread.line)?.join('\n') === thread.code);
  const fileFindings = open && reviewResult ? reviewResult.findings.filter(finding =>
    findingInResults(reviewResult, finding) && finding.path === file.filename && finding.state !== 'WITHDRAWN') : [];
  const anchoredFindings = fileFindings.filter(finding => {
    const lines = findingLines(finding);
    if (lines === null) return false;
    if (fullDiff && finding.validatedHeadSha === findingHeadSha) return true;
    return finding.excerpt.length === lines.endLine - lines.startLine + 1
      && sideLines(lines.side, lines.startLine, lines.endLine)?.join('\n') === finding.excerpt.join('\n');
  });

  const ranges: Record<ReviewSide, Array<{ start: number; end: number }>> = { LEFT: [], RIGHT: [] };
  const mark = (side: string | null, start: number | null, end: number | null) => {
    if (start !== null && end !== null) ranges[side === 'LEFT' ? 'LEFT' : 'RIGHT'].push({ start, end });
  };
  for (const { payload } of anchoredThreads) {
    if (!payload.outdated && !payload.resolved) mark(payload.side, payload.startLine ?? payload.line, payload.line);
  }
  for (const thread of anchoredLocalThreads) {
    if (!thread.resolved) mark(thread.side, thread.startLine ?? thread.line, thread.line);
  }
  for (const finding of anchoredFindings) {
    if (finding.state === 'OPEN') mark(finding.side, finding.startLine ?? finding.endLine, finding.endLine);
  }
  ranges.LEFT.sort((a, b) => a.start - b.start);
  ranges.RIGHT.sort((a, b) => a.start - b.start);
  const threadsAt = indexReviewLines(anchoredThreads, ({ payload }) => payload.outdated ? null : payload);
  const localThreadsAt = indexReviewLines(anchoredLocalThreads, thread => thread);
  const findingsAt = indexReviewLines(anchoredFindings, finding => ({ side: finding.side, line: finding.endLine }));
  const commentedLeft = rangeCursor(ranges.LEFT);
  const commentedRight = rangeCursor(ranges.RIGHT);
  const placedThreads = new Set<PullRequestDetailDto['recentActivity'][number]>();
  const placedPending = new Set<InlineReviewCommentDto['draftItemId']>();
  const placedLocalThreads = new Set<string>();
  const placedFindings = new Set<string>();
  const navigationFinding = anchoredFindings.find(finding => finding.id === agentReview?.navigation?.findingId);
  const navigation = navigationFinding === undefined ? null : findingLines(navigationFinding);

  useEffect(() => {
    if (!selectingRange) return;
    const finishSelection = () => dispatchRange({ type: 'finish' });
    const cancelSelection = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      // Captured and handled first, so the screen's own Escape does not also exit zoom or close the pull request.
      event.preventDefault();
      dispatchRange({ type: 'clear' });
    };
    window.addEventListener('mouseup', finishSelection);
    window.addEventListener('blur', finishSelection);
    window.addEventListener('keydown', cancelSelection, true);
    return () => {
      window.removeEventListener('mouseup', finishSelection);
      window.removeEventListener('blur', finishSelection);
      window.removeEventListener('keydown', cancelSelection, true);
    };
  }, [selectingRange]);

  const loadContent = async () => {
    if (content !== null) return content;
    if (loadFileContent === undefined) return null;
    setContentLoading(true);
    setContentError(null);
    try {
      const value = await loadFileContent(file.filename, fullDiff ? undefined : baseSha, fullDiff ? undefined : headSha);
      setContent(value);
      return value;
    }
    catch (error) {
      setContentError(errorMessage(error));
      return null;
    }
    finally {
      setContentLoading(false);
    }
  };

  const expand = async (key: string) => {
    const loaded = await loadContent();
    if (loaded === null) return;
    setExpansions(previous => new Map(previous).set(key, (previous.get(key) ?? 0) + 1));
  };

  const selectLine = (side: ReviewSide, line: number, extend: boolean, row: number) => {
    if (submitting) return;
    setReviewError(null);
    dispatchRange({ type: 'select', side, line, extend: extend && multiLine, row });
  };

  const startLineSelection = (
    side: ReviewSide,
    line: number,
    press: Pick<MouseEvent, 'shiftKey' | 'clientX' | 'clientY'>,
    oldLine: number | null,
    newLine: number | null,
    row: number,
  ) => {
    if (submitting) return;
    setReviewError(null);
    pressPoint.current = { x: press.clientX, y: press.clientY };
    dispatchRange({ type: 'start', side, line, extend: press.shiftKey && multiLine, oldLine, newLine, row });
  };

  const comment = () => selection === null ? null : inlineReviewComment(file.filename, reviewBody, selection, headSha ?? null);
  // Revealed unchanged lines can still go to the agent, but the host would refuse them as review comments.
  const reviewBlocker = selection === null ? null : lineCommentBlocker(hunks, selection.side, selection.start, selection.end);

  // Suggestions change the head file, so deleted (LEFT) lines cannot be suggested.
  const suggestionLines = selection?.side === 'RIGHT' ? sideLines('RIGHT', selection.start, selection.end) : null;

  const closeComposer = () => {
    setReviewBody('');
    dispatchRange({ type: 'clear' });
    setPreview(false);
    commentKey.current = null;
  };

  const addPending = async () => {
    const value = comment();
    if (value === null || !review?.canReview || reviewBlocker !== null || submissionInFlight.current) return;
    const codeLines = value.commitId === null ? [] : captureReviewCodeLines(file.patch, value);
    await review.onPendingCommentsChange({ kind: 'add', comment: codeLines.length > 0 ? { ...value, codeLines } : value });
    closeComposer();
  };

  const postNow = async () => {
    const value = comment();
    if (value === null || !review?.canReview || reviewBlocker !== null || submissionInFlight.current) return;
    submissionInFlight.current = true;
    setPosting(true);
    setReviewError(null);
    commentKey.current ??= crypto.randomUUID();
    try {
      await submitInlineReviewComment(
        bridge, review.repo, review.number, value, commentKey.current, review.onDetailChange);
      closeComposer();
    }
    catch (error) {
      setReviewError(errorMessage(error));
    }
    finally {
      submissionInFlight.current = false;
      setPosting(false);
    }
  };

  const askAgent = async () => {
    const value = comment();
    if (value === null || onAskAgent === undefined || onAskAgentDisabled || submissionInFlight.current) return;
    submissionInFlight.current = true;
    const lines = sideLines(value.side, value.startLine ?? value.line, value.line);
    const gutter = bodyRef.current?.closest('.pull-diff-file')?.querySelector<HTMLButtonElement>(
      `[aria-label="Select ${value.side === 'LEFT' ? 'old' : 'new'} line ${value.line}"]`);
    setSendingToAgent(true);
    setReviewError(null);
    try {
      await onAskAgent({ comment: value, baseSha: baseSha ?? null, code: lines?.join('\n') ?? '' });
      closeComposer();
      requestAnimationFrame(() => gutter?.focus());
    }
    catch (error) {
      setReviewError(errorMessage(error));
    }
    finally {
      submissionInFlight.current = false;
      setSendingToAgent(false);
    }
  };

  let renderedRow = 0;
  const codeRow = (displayRow: DisplayRow) => {
    const row = renderedRow++;
    const oldLine = displayRow.oldLine;
    const newLine = displayRow.newLine;
    const target = reviewTarget(oldLine, newLine);
    const rowSelected = selection !== null && row >= selection.rowStart && row <= selection.rowEnd;
    const composerAfter = selection?.rowEnd === row;
    const rowComments = commentsAt(oldLine, newLine);
    rowComments.forEach(comment => placedPending.add(comment.draftItemId));
    const rowSide: ReviewSide | null = newLine !== null ? 'RIGHT' : oldLine !== null ? 'LEFT' : null;
    const rowLine = rowSide === 'RIGHT' ? newLine : oldLine;
    const rowFindings = findingsAt(oldLine, newLine);
    rowFindings.forEach(finding => placedFindings.add(finding.id));
    const navigationLine = navigation?.side === 'LEFT' ? oldLine : newLine;
    const inNavigatedRange = navigation !== null
      && navigationLine !== null
      && navigation.path === file.filename
      && navigationLine >= navigation.startLine
      && navigationLine <= navigation.endLine;
    const commented = commentedLeft(oldLine) || commentedRight(newLine);
    const rowThreads = threadsAt(oldLine, newLine);
    rowThreads.forEach(activity => placedThreads.add(activity));
    const rowLocalThreads = localThreadsAt(oldLine, newLine);
    rowLocalThreads.forEach(thread => placedLocalThreads.add(thread.id));
    /** The selection call takes both line numbers whichever side was clicked. */
    const lineSelection = (side: ReviewSide, line: number) => ({
      onMouseDown: (event: ReactMouseEvent) => {
        if (event.button !== 0) return;
        event.preventDefault();
        startLineSelection(side, line, event, oldLine, newLine, row);
      },
      onKeyDown: (event: ReactKeyboardEvent) => {
        if (event.key !== 'Enter' && event.key !== ' ') return;
        event.preventDefault();
        selectLine(side, line, event.shiftKey, row);
      },
    });
    /** One gutter cell. */
    const lineCell = (side: ReviewSide, line: number | null) => (
      <td className="is-line">
        {line !== null && canComment && (
          <button type="button"
            disabled={submitting}
            aria-label={`Select ${side === 'LEFT' ? 'old' : 'new'} line ${line}`}
            {...lineSelection(side, line)}>{line}</button>
        )}
        {line !== null && !canComment && line}
      </td>
    );
    return (
      <Fragment key={displayRow.key}>
        <tr
          className={`is-${displayRow.kind}${rowSelected ? ' is-selected' : ''}${inNavigatedRange ? ' is-review-target' : ''}${commented ? ' is-commented' : ''}`}
          data-diff-row={rowSide === null || rowLine === null ? undefined : `${file.filename}:${rowSide}:${rowLine}`}
          // Moves count too: an enter dropped inside the 3px press slop fires only once, so the row would otherwise stay unselected.
          onMouseEnter={selectingRange ? dragOverRow(oldLine, newLine, row) : undefined}
          onMouseMove={selectingRange ? dragOverRow(oldLine, newLine, row) : undefined}>
          {lineCell('LEFT', oldLine)}
          {lineCell('RIGHT', newLine)}
          <td className="is-source">
            {canComment && target !== null && (
              <button type="button" className="pull-diff-code__add-comment"
                disabled={submitting}
                aria-label={`Add a comment on ${target.side === 'RIGHT' ? 'new' : 'old'} line ${target.line}`}
                {...lineSelection(target.side, target.line)}
                onClick={event => {
                  if (event.detail === 0) selectLine(target.side, target.line, event.shiftKey, row);
                }}>+</button>
            )}
            <span>{displayRow.kind === 'add' ? '+' : displayRow.kind === 'del' ? '−' : ' '}</span><SourceCode text={displayRow.content} language={language} />
          </td>
        </tr>
        {agentReview !== undefined && rowFindings.map(finding => (
          <tr className={`is-review-thread is-review-finding is-${displayRow.kind}`} key={`finding:${finding.id}`}><td colSpan={3}>
            <DiffFindingCard agentReview={agentReview} finding={finding} />
          </td></tr>
        ))}
        {reviewThreads && rowThreads.map(activity => (
          <tr className={`is-review-thread is-${displayRow.kind}`} key={`thread:${activity.remoteId}`}><td colSpan={3}>
            <ReviewThread {...reviewThreads} activity={activity} viewerLogin={viewer?.login} showCode={false}
              pendingReview={review === undefined ? undefined : { target: review, comments: review.pendingComments, onChange: review.onPendingCommentsChange }} />
          </td></tr>
        ))}
        {localReview && rowLocalThreads.map(thread => <tr className="is-review-thread is-local-review-thread" key={`local:${thread.id}`}>
          <td colSpan={3}><LocalReviewThreadCard {...localReview} thread={thread} showCode={false} /></td>
        </tr>)}
        {review && rowComments.map((comment, index) => (
          <PendingReviewCommentRow
            key={comment.draftItemId ?? `${comment.side}:${comment.startLine ?? comment.line}:${comment.line}:${index}`}
            comment={comment}
            rowKind={displayRow.kind}
            viewer={viewer}
            repository={review.repo}
            suggestion={comment.side === 'RIGHT' ? {
              startLine: comment.startLine ?? comment.line,
              lines: sideLines('RIGHT', comment.startLine ?? comment.line, comment.line),
            } : undefined}
            {...pendingEditor(comment, review.onPendingCommentsChange)}
          />
        ))}
        {composerAfter && !selectingRange && (
          <tr ref={picked} className={`is-review-composer is-${displayRow.kind}`}><td colSpan={3}>
            <ReviewLineComposer
              heading={rangeHeading(selection)}
              viewer={viewer}
              review={review}
              canReview={canReview}
              reviewDisabledReason={reviewBlocker}
              body={reviewBody}
              onBodyChange={setReviewBody}
              preview={preview}
              onPreviewChange={setPreview}
              error={reviewError}
              onError={setReviewError}
              bodyRef={bodyRef}
              suggestion={selection.side === 'RIGHT' ? { startLine: selection.start, lines: suggestionLines } : undefined}
              submitting={submitting}
              posting={posting}
              askAgent={onAskAgent === undefined ? undefined : {
                sending: sendingToAgent,
                disabledReason: onAskAgentDisabled,
                onSend: () => { void askAgent(); },
              }}
              onCancel={closeComposer}
              onAddPending={addPending}
              onPostNow={() => { void postNow(); }} />
          </td></tr>
        )}
      </Fragment>
    );
  };

  const contextRows = (key: string, oldStart: number, newStart: number, start: number, end: number) =>
    Array.from({ length: end - start }, (_, offset) => {
      const index = start + offset;
      return codeRow({
        key: `${key}:${index}`,
        kind: 'context',
        oldLine: oldStart + index,
        newLine: newStart + index,
        content: newLines[newStart + index - 1] ?? oldLines[oldStart + index - 1] ?? '',
      });
    });

  let previousOld = 1;
  let previousNew = 1;
  // A fully opened gap joins a hunk to the rows above it, so the run a scope line may repeat starts at the last gap still folded.
  let visibleFrom = 1;
  const lastHunk = hunks[hunks.length - 1];
  const trailingOld = lastHunk ? lastHunk.oldStart + lastHunk.oldCount : 1;
  const trailingNew = lastHunk ? lastHunk.newStart + lastHunk.newCount : 1;
  // A renamed file's base copy sits at its old path, which the content read never finds, so a missing side must not cap the count at 0.
  const trailingOldCount = oldLines.length - trailingOld + 1;
  const trailingNewCount = newLines.length - trailingNew + 1;
  const trailingCount = content === null ? null : Math.max(0, Math.min(
    content.oldContent == null ? trailingNewCount : trailingOldCount,
    content.newContent == null ? trailingOldCount : trailingNewCount,
  ));
  const trailingShown = revealedGap(trailingCount ?? 0, expansions.get('trailing') ?? 0, 'trailing').top;

  return (
    <article className={`pull-diff-file${selectingRange ? ' is-selecting' : ''}`} data-file-card={file.filename}>
      <div ref={head} className="pull-diff-file__header">
        <button type="button" className="pull-diff-file__toggle" title={file.filename} onClick={onToggle} aria-expanded={open}>
          <ChevronRight className={`pull-diff-file__chevron${open ? ' is-open' : ''}`} size={16} aria-hidden="true" />
          <span className="pull-diff-file__path" aria-label={file.filename}>
            {directory && <span className="pull-diff-file__directory"><bdi dir="ltr">{directory}</bdi></span>}
            <span className="pull-diff-file__name">{filename}</span>
          </span>
        </button>
        <CopyLinkButton value={file.filename} label="file path" />
        <span className="pull-diff-file__status">{file.status}</span>
        <span className="pull-diff-file__stats">
          <span>+{file.additions}</span><span>−{file.deletions}</span>
        </span>
        <span className="pull-diff-file__blocks" aria-hidden="true">
          {blocks.map((kind, index) => <i className={`is-${kind}`} key={index} />)}
        </span>
      </div>
      {open && file.patch === null && (
        <div className="pull-diff-file__empty">Binary file or diff unavailable.</div>
      )}
      {open && file.patch !== null && hunks.length === 0 && (
        <div className="pull-diff-file__empty">No textual diff was returned.</div>
      )}
      {open && hunks.length > 0 && (
        <div className="pull-diff-file__code-scroll">
          {contentError && <p className="pull-diff-file__content-error" role="alert">{contentError}</p>}
          <table className="pull-diff-code">
            <colgroup>
              <col className="pull-diff-code__line-column" />
              <col className="pull-diff-code__line-column" />
              <col />
            </colgroup>
            <tbody>
            {hunks.map((hunk, hunkIndex) => {
              const oldStart = previousOld;
              const newStart = previousNew;
              const hiddenLines = Math.max(0, Math.min(hunk.oldStart - oldStart, hunk.newStart - newStart));
              previousOld = hunk.oldStart + hunk.oldCount;
              previousNew = hunk.newStart + hunk.newCount;
              const gapKey = `before-${hunkIndex}`;
              const gap = revealedGap(hiddenLines, expansions.get(gapKey) ?? 0, hunkIndex === 0 ? 'leading' : 'between');
              const remaining = hiddenLines - gap.top - gap.bottom;
              if (remaining > 0) visibleFrom = hunk.newStart - gap.bottom;
              return (
                <Fragment key={`${hunk.header}:${hunkIndex}`}>
                  {contextRows(gapKey, oldStart, newStart, 0, gap.top)}
                  {remaining > 0 && (
                    <tr className="is-gap"><td colSpan={3}>
                      {loadFileContent === undefined
                        ? `↕ ${remaining} unmodified lines`
                        : <button type="button" disabled={contentLoading}
                            onClick={() => { void expand(gapKey); }}>↕ {remaining} unmodified lines</button>}
                    </td></tr>
                  )}
                  {contextRows(gapKey, oldStart, newStart, hiddenLines - gap.bottom, hiddenLines)}
                  {hunkScope(hunks, hunkIndex, newLines, visibleFrom).map(scope => (
                    <tr className="is-scope" key={`scope:${scope.newLine ?? 'name'}`}>
                      <td className="is-line">{scope.oldLine}</td>
                      <td className="is-line">{scope.newLine}</td>
                      <td className="is-source"><span /><SourceCode text={scope.text} language={language} /></td>
                    </tr>
                  ))}
                  {hunk.rows.map((row, rowIndex) => codeRow({ ...row, key: `${hunkIndex}:${rowIndex}` }))}
                </Fragment>
              );
            })}
            {contextRows('trailing', trailingOld, trailingNew, 0, trailingShown)}
            {loadFileContent !== undefined && (trailingCount === null || trailingShown < trailingCount) && (
              <tr className="is-gap is-trailing"><td colSpan={3}><button type="button" disabled={contentLoading}
                onClick={() => { void expand('trailing'); }}>
                {contentLoading ? 'Loading unchanged lines…' : trailingCount === null
                  ? '↕ Show unchanged lines below'
                  : `↕ ${trailingCount - trailingShown} unmodified lines`}
              </button></td></tr>
            )}
            </tbody>
          </table>
        </div>
      )}
      {open && reviewThreads && <UnplacedReviewThreads
        reviewThreads={reviewThreads}
        pendingReview={review === undefined ? undefined : { target: review, comments: review.pendingComments, onChange: review.onPendingCommentsChange }}
        viewerLogin={viewer?.login}
        activities={fileThreads.filter(activity => !placedThreads.has(activity))}
        label={fullDiff ? 'Review comments outside the visible lines' : 'Review comments on the full pull request'}
      />}
      {open && localReview && <UnplacedLocalReviewThreads localReview={localReview}
        threads={fileLocalThreads.filter(thread => !placedLocalThreads.has(thread.id))} baseSha={baseSha} headSha={headSha} />}
      {open && agentReview && <UnplacedAgentFindings agentReview={agentReview}
        findings={fileFindings.filter(finding => !placedFindings.has(finding.id))}
        label="Review findings outside the visible lines" />}
      {open && review !== undefined && <PendingReviewCards items={review.reviewDraft?.items.filter(item =>
        item.path === file.filename && item.replyToCommentId == null && !placedPending.has(item.id)) ?? []}
        repository={review.repo} viewer={viewer} diff={{ files: [file], headSha: headSha ?? null }} onChange={review.onPendingCommentsChange} />}
    </article>
  );
}

function DiffFindingCard({ agentReview, finding, showCode = false }: {
  agentReview: AgentReviewProjection;
  finding: ReviewFindingDto;
  showCode?: boolean;
}) {
  const { actions, busy, error } = useFindingActions({
    review: agentReview.review,
    onReviewChange: agentReview.onReviewChange,
    onNavigate: finding => agentReview.onOpenInReview(finding.id),
  });
  return <>
    <ReviewFindingCard review={agentReview.review} finding={finding}
      viewerLogin={agentReview.viewer?.login ?? ''} viewerAvatarUrl={agentReview.viewer?.avatarUrl ?? null}
      place={showCode ? 'file' : 'inline'} actions={actions} busy={busy} />
    {error !== null && <div className="agr-error" role="alert">{error}</div>}
  </>;
}

function UnplacedAgentFindings({ agentReview, findings, label }: {
  agentReview: AgentReviewProjection;
  findings: ReviewFindingDto[];
  label: string;
}) {
  if (findings.length === 0) return null;
  return <section className="pull-diff-threads" aria-label={label}>
    <p>{label}</p>
    {findings.map(finding => <DiffFindingCard key={finding.id} agentReview={agentReview} finding={finding} showCode />)}
  </section>;
}

function UnplacedLocalReviewThreads({ localReview, threads, baseSha, headSha }: {
  localReview: LocalReviewThreads;
  threads: LocalReviewThreadDto[];
  baseSha?: string;
  headSha?: string;
}) {
  if (threads.length === 0) return null;
  return <section className="pull-diff-threads" aria-label="Local review comments outside the visible lines">
    <p>Local review comments outside the visible lines</p>
    {threads.map(thread => <LocalReviewThreadCard key={thread.id} {...localReview} thread={thread}
      outdated={!localReviewMatchesRevision(thread, baseSha, headSha)} />)}
  </section>;
}

function UnplacedReviewThreads({ reviewThreads, viewerLogin, activities, label, pendingReview }: {
  reviewThreads: ReviewThreads;
  viewerLogin?: string;
  activities: PullRequestDetailDto['recentActivity'];
  label: string;
  pendingReview?: Parameters<typeof ReviewThread>[0]['pendingReview'];
}) {
  if (activities.length === 0) return null;
  return <section className="pull-diff-threads" aria-label={label}>
    <p>{label}</p>
    {activities.map(activity => <ReviewThread {...reviewThreads} activity={activity} viewerLogin={viewerLogin} key={activity.remoteId} pendingReview={pendingReview} />)}
  </section>;
}

type PendingReviewCardProps = {
  comment: InlineReviewCommentDto;
  viewer?: PullRequestViewer | null;
  repository: string;
  suggestion?: SuggestionBase;
  showLocation?: boolean;
  codeLines?: ReviewCommentLine[];
  delivery?: 'RESERVED' | 'UNCERTAIN';
  editBody: string | null;
  onEdit: (body: string | null) => void;
  onSave: () => void | Promise<void>;
  onDiscard: () => void | Promise<void>;
};

export function PendingReviewCommentRow({ rowKind, ...card }: PendingReviewCardProps & { rowKind: DisplayRow['kind'] }) {
  return (
    <tr className={`is-pending-review is-${rowKind}`}>
      <td colSpan={3}>
        <PendingReviewCard {...card} />
      </td>
    </tr>
  );
}

export function PendingReviewCard({ comment, viewer, repository, suggestion, showLocation, codeLines = [], delivery, editBody, onEdit, onSave, onDiscard }: PendingReviewCardProps) {
  const { busy, error, run } = useAsyncAction();
  const save = () => { void run(async () => { await onSave(); }); };
  const endLabel = `${comment.side === 'RIGHT' ? 'R' : 'L'}${comment.line}`;
  const isRange = comment.startLine !== null && comment.startLine !== comment.line;
  const startSide = comment.startSide ?? comment.side;
  const startLabel = `${startSide === 'RIGHT' ? 'R' : 'L'}${comment.startLine ?? comment.line}`;
  const hasCode = codeLines.length > 0;
  const title = showLocation && comment.replyToCommentId == null
    ? <ReviewThreadCodeTitle path={comment.path} line={hasCode ? null : comment.line} side={comment.side} startLine={comment.startLine} />
    : <span className="lrc__title">{showLocation ? <>{comment.path && <code>{comment.path} · </code>}Reply to thread</>
      : <>Comment on {isRange ? 'lines' : 'line'} <strong>{isRange ? `${startLabel}–${endLabel}` : endLabel}</strong></>}</span>;
  const startLine = comment.startLine ?? comment.line;
  const suggestionBase = suggestion ?? (hasCode && comment.side === 'RIGHT' && codeLines.length === comment.line - startLine + 1
    ? { startLine, lines: codeLines.map(line => line.text) } : undefined);

  return (
    <ReviewThreadCard className="pull-diff-pending" resolved={false} title={title}
      code={hasCode && <CodeExcerpt path={comment.path} lines={codeLines} />}
      badges={<span className="pull-diff-pending__badge">{delivery === 'RESERVED' ? 'Sending…' : delivery === 'UNCERTAIN' ? 'Delivery unconfirmed' : 'Pending'}</span>}
      controls={editBody === null && delivery === undefined && <footer className="lrc__foot pull-diff-pending__actions">
        <button type="button" className="lrc__action" disabled={busy} onClick={() => onEdit(comment.body)}>Edit</button>
        <button type="button" className="lrc__action is-destructive" disabled={busy} onClick={() => { void run(async () => { await onDiscard(); }); }}>Discard</button>
        {error && <span role="alert">{error}</span>}
      </footer>}>
      <ReviewThreadMessage timestamp={null} author={<strong>{viewer?.login || 'You'}</strong>}
        avatar={<Avatar login={viewer?.login ?? ''} avatarUrl={viewer?.avatarUrl} size={22} allowGitHubFallback={false} />}>
        {editBody === null || delivery !== undefined ? <MarkdownBody body={comment.body} repository={repository} suggestion={suggestionBase} />
          : <MarkdownEditor value={editBody} onChange={onEdit} repository={repository} suggestion={suggestionBase}
            autoFocus ariaLabel="Edit pending review comment" busy={busy} error={error}
            onSubmit={() => { if (editBody.trim()) save(); }}>
            <Button size="sm" type="button" disabled={busy || !editBody.trim()} onClick={save}>Save</Button>
            <Button variant="ghost" size="sm" type="button" disabled={busy} onClick={() => onEdit(null)}>Cancel</Button>
          </MarkdownEditor>}
      </ReviewThreadMessage>
    </ReviewThreadCard>
  );
}

/** The comments the user wrote themself that still wait in their review. */
export function pendingManualComments(items: readonly ReviewDraftItemDto[]): ReviewDraftItemDto[] {
  return items.filter(item => item.source === 'MANUAL' && !item.published && (item.included || item.publication !== null));
}

export function PendingReviewCards({ items, repository, number, route, diff, viewer, onChange }: {
  items: readonly ReviewDraftItemDto[];
  repository: string;
  number?: number;
  route?: PullRequestRoute;
  diff?: ReviewCommentDiff;
  viewer?: PullRequestViewer | null;
  onChange: PendingReviewCommentChange;
}) {
  const pendingEditor = usePendingCommentEditor('cards:pendingEdit');
  const pending = pendingManualComments(items);
  const uncapturedHeads = diff === undefined ? pending.flatMap(item =>
    item.commitId !== null && item.replyToCommentId == null && item.side === 'RIGHT' && !item.codeLines?.length ? [item.commitId] : []) : [];
  const storedDiff = useReviewCommentDiff(repository, uncapturedHeads.length > 0 ? number : undefined, [...new Set(uncapturedHeads)].sort().join(','), route);
  if (pending.length === 0) return null;
  return <section className="pending-review-cards" aria-label="Pending review comments">
    {pending.map(item => {
      const comment = { ...item, draftItemId: item.id, startSide: item.startLine === null ? null : item.side };
      const state = item.publication?.state;
      const delivery = state === 'RESERVED' || state === 'UNCERTAIN' ? state : undefined;
      return <PendingReviewCard key={item.id} comment={comment} repository={repository} viewer={viewer} showLocation delivery={delivery}
        codeLines={reviewCommentDiffLines(diff ?? storedDiff, comment)}
        {...pendingEditor(comment, onChange)} />;
    })}
  </section>;
}

export async function submitInlineReviewComment(
  bridge: Pick<Bridge, 'postPrReviewComment'>,
  repo: string,
  number: number,
  comment: InlineReviewCommentDto,
  key: string,
  onDetailChange: (detail: PullRequestDetailDto) => void,
) {
  const detail = await bridge.postPrReviewComment(repo, number, comment, key);
  onDetailChange(detail);
  recordAttentionAction(pullRequestAttentionKey(detail), 'comment');
}

/** Stands in while a file card has no review; its actions are unreachable without one. */
export const PLACEHOLDER_REVIEW = { id: '', repo: '', number: 0, draft: null } as unknown as AgentReviewDto;
type ReviewTarget = { side: ReviewSide; line: number };
type DisplayRow = DiffRow & { key: string };

export function reviewTarget(oldLine: number | null, newLine: number | null): ReviewTarget | null {
  if (newLine !== null) return { side: 'RIGHT', line: newLine };
  if (oldLine !== null) return { side: 'LEFT', line: oldLine };
  return null;
}

function sourceLines(content: string | null | undefined) {
  if (!content) return [];
  const lines = content.replace(/\r\n/g, '\n').split('\n');
  if (lines[lines.length - 1] === '') lines.pop();
  return lines;
}

function changeBlocks(additions: number, deletions: number): Array<'add' | 'del' | 'empty'> {
  const total = additions + deletions;
  if (total === 0) return Array.from({ length: 5 }, () => 'empty');
  const added = Math.round((additions / total) * 5);
  return Array.from({ length: 5 }, (_, index) => index < added ? 'add' : 'del');
}

/** Normalizes both git letter statuses (M/A/D/R) and GitHub word statuses
 *  ("modified", "removed", …) to one status badge. First-letter alone would
 *  collide: "removed" and "renamed" both start with R. */
function fileStatusBadge(status: string): { kind: string; title: string } {
  const normalized = status.toLowerCase();
  if (normalized === 'a' || normalized === 'added') return { kind: 'added', title: 'added' };
  if (normalized === 'd' || normalized === 'removed' || normalized === 'deleted') return { kind: 'removed', title: 'removed' };
  if (normalized === 'r' || normalized === 'renamed') return { kind: 'renamed', title: 'renamed' };
  if (normalized === 'm' || normalized === 'modified' || normalized === 'changed') return { kind: 'modified', title: 'modified' };
  return { kind: 'other', title: status };
}
