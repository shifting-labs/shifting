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

import { moveTab } from '../tabNavigation';
import { Button } from '@shifting/ui/slate';
import { AgentSetupNotice, useAgentAvailability } from './availability';
import { TaskShortcuts } from './TaskShortcuts';
import PickedText from './PickedText';
import { usePickedDraft } from './usePickedDraft';
import { prepareNewTaskInput, usePreparedNewTaskInput, type NewTaskInput } from './preparedInput';
import PageChips from './PageChips';
import { joinPages, savedPath, splitPages, type PageBlock } from './pageBlocks';
import { useTaskSuggestions } from './useTaskSuggestions';
import { editReferenceDraft, referenceDraft, removeReferenceDraft, type ComposerReference } from './composerReference';
import { notifyJiraChanged, type JiraIssue } from '../jira/contracts';
import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Archive, ArchiveRestore, Check, Circle, Link2, LoaderCircle, Plus, Trash2 } from 'lucide-react';
import { DeleteTasksDialog } from './DeleteTasksDialog';
import { Chevron } from '../Chevron';
import { INTERACTIVE_LANE_ID, displayModelName, isDeepSeekKeyLane, laneDefaults, laneLabel, providerAvailable } from '../settings/model';
import { settingsRoute } from '../settings/routes';
import { getCached, setCached } from '../dataCache';
import { pollVisible } from '../ide/pollVisible';
import Toast from '../Toast';
import { GOALS_CHANGED } from '../workitems/changes';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { notifyIssueDevelopmentChanged, type DevelopmentIssue } from '../workspaces/issueDevelopment';
import { workspaceAgentTaskRoute, workspaceRoute } from '../workspaces/model';
import { LinkedWorkList, useLinkedWorkspaceWork } from './LinkedWorkspaceWork';
import { TaskSourceAttachment } from './TaskSourceAttachment';
import { useTaskWorkItem, WorkItemPrompt, type TaskWorkItem } from './WorkItemPrompt';
import { ProviderIcon } from './ProviderIcon';
import TaskHeader from './TaskHeader';
import { launchDefaults } from './StartDevelopmentDialog';
import { lastTaskStart, rememberTaskStart } from './taskStartPreferences';
import { AutomationControl } from './AutomationControl';
import Composer, { ComposerAttachments } from '../Composer';
import McpServerPicker from './McpServerPicker';
import AddWork from './AddWork';
import ComposerModelControls from './ComposerModelControls';
import RepositoryPicker from './RepositoryPicker';
import '../css/agents.css';
import type {
  AgentTaskActivityDto, AgentTaskChangesDto, AgentTaskDto, AgentTaskStartupPhase, CherryPickExecution, CiAutofixRunDto, DevelopmentAutomationDto,
  ItemStartChoice, ModelOptionDto, ModelProviderDto, ModelSettingsDto, UserProfileDto,
} from '../types';
import { acceptsImages, createTaskCreationTracker, type AgentBridgePort, type TaskCreationTracker } from './model';
import { agentProviderUnavailableFrom, CHECKING_ACCEPTANCE, unconfirmedRequest } from './contracts';
import { pasteImage } from './clipboard';
import { cacheJiraLinks } from '../githubReference';
import { ImageAttachment } from './ImageAttachment';
import { ATTENTION_SEED, issueAttentionKey } from '../home/attention';
import type { TaskAttention } from './attention';
import { taskArchived, taskBusy } from './taskStatus';
import { TaskItemCard, TaskItemRow, TaskTypeIcon, viewerInitials, type TaskItemHandlers } from './TaskListCards';
import { TASK_TYPES, cherryPickItem, ciFixItem, developmentItem, groupTaskList, latestCiRuns, reviewItem, type TaskListItem, type TaskType, type WorkByTask } from './taskList';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { errorMessage } from '../errorMessage';
import { AboutChip, withAbout, type About } from '../ContextChip';

export type DraftImage = { id: string; name: string; url: string };
export type TaskModelSelection = { model: string; effort: string | null; serviceTier?: string | null };

/** A provider, model and effort chosen before the composer opened. */
export type TaskLaunch = ({ laneId: string } & TaskModelSelection) | ItemStartChoice;
type TaskTab = 'active' | 'archived';

/** How often the starting screen asks which creation step the in-flight request is in. */
const STARTUP_POLL_MS = 500;

interface AgentTasksViewProps {
  workspaceId: string;
  workByTask?: WorkByTask;
  /** A retained composer settles its request in the background without taking over navigation. */
  active?: boolean;
  /** "owner/repo" new tasks start in, named by the chip above the composer. */
  repository?: string;
  /** Whether the workspace's provider supports backports; the composer offers @backport only then. */
  backports?: boolean;
  sourceIssueNumber?: number | null;
  onOpenCreatedTask?: (task: AgentTaskDto) => void;
  /** Electron's bridge unless a test supplies its own. */
  bridge?: AgentBridgePort;
  /** The route owns which task is open, so opening one is a navigation. */
  onOpenTask: (taskId: string) => void;
  onOpenReview: (review: AgentReviewDto) => void;
  onOpenReviewWorkspace?: (review: AgentReviewDto) => void;
  onOpenCherryPick?: (execution: CherryPickExecution) => void;
  /** A CI fix that neither a task nor a cherry-pick started opens on its pull request. */
  onOpenPullRequest?: (number: number, repo: string) => void;
  /** Goes where a review, cherry-pick or CI fix begins. */
  onNewItem?: (type: Exclude<TaskType, 'dev'>) => void;
  /** The workspace's tasks and what they wait on, re-read for all its pages; without it the list shows what it loaded. */
  taskAttention?: TaskAttention;
  /** Where a provider that is not ready gets fixed. */
  onOpenSettings?: () => void;
  /** A launch chosen before the composer opened; the person may change it until the first message creates a task. */
  launch?: TaskLaunch;
  mcpServerId?: string;
  /** Words the composer opens with, such as a task a web page's Ask suggested. */
  mcpDraft?: string;
  /** What the first message is about, from Google Workspace's "Ask about this", shown as a chip above the words. */
  mcpAbout?: About;
  onMcpLaunchTaken?: () => void;
  /** An instruction prepared for the source issue, which the person reviews before sending. */
  initialDraft?: string;
  /** The source issue's ended task this composer starts another attempt after; the issue's task opens otherwise. */
  replaces?: string;
  /** The work item a task without a source is for; the task the composer creates becomes its attempt. */
  workItemId?: string;
  /** The start was already decided, as by an Epic's Run: the composer sends its message itself once it has loaded. */
  autoStart?: boolean;
  /** The composer took that start; a composer opened later must not send it again. */
  onAutoStart?: () => void;
}

/**
 * Why a task cannot be created right now, or null when it can.
 *
 * Creation needs a provider that is ready and a model it actually offers; the backend refuses
 * anything less, so the button is disabled with the reason rather than letting the POST fail.
 */
export function creationBlocker(
  catalog: ModelSettingsDto | null,
  laneId: string,
  selection: TaskModelSelection | null,
): string | null {
  // No catalog yet means the settings fetch is still in flight, not that the provider is unchecked:
  // the backend lists every driver with a probed readiness, so there is no "unchecked" state.
  if (catalog === null) return null;
  const provider = catalog.providers.find((candidate) => candidate.id === laneId) ?? null;
  if (provider === null) {
    if (isDeepSeekKeyLane(laneId)) return 'DeepSeek key removed. Add a key in Models settings and start a new task.';
    return `${laneLabel(laneId)} is not available in this build.`;
  }
  if (!providerAvailable(provider.readiness)) {
    return 'Choose an available provider below, or configure one in settings.';
  }
  if (selection === null || !provider.models.some((model) => model.id === selection.model)) {
    return isDeepSeekKeyLane(laneId)
      ? 'No DeepSeek model is available yet. Check the key in Models settings.'
      : `No ${laneLabel(laneId)} model is available yet. Checking the provider in Workspace settings also fetches its models.`;
  }
  return null;
}

/**
 * Everything creating a task needs: the list, the catalog, the chosen model, the draft, why
 * creation is blocked, and the create call itself — shared by the Tasks page and the Home hero.
 */
export function useAgentTaskCreation({ workspaceId, repository, initialLaunch, bridge, onOpenTask, sourceIssueNumber = null, sourceJira = null, onOpenCreatedTask, initialDraft, replaces,
  workItemId, autoStart = false, onAutoStart, taskAttention, active = true }: {
  workspaceId: string;
  repository?: string;
  active?: boolean;
  sourceJira?: JiraIssue | null;
  /** A prepared launch takes precedence over the workspace's previous manual start. */
  initialLaunch?: TaskLaunch;
  bridge: () => AgentBridgePort;
  onOpenTask: (taskId: string) => void;
  sourceIssueNumber?: number | null;
  onOpenCreatedTask?: (task: AgentTaskDto) => void;
  /** A prepared instruction; the issue's default text does not replace it. */
  initialDraft?: string;
  /** The source's ended task a new attempt replaces, which the composer does not open. */
  replaces?: string;
  /** The work item a task without a source is for. */
  workItemId?: string;
  /** The start was already decided: the message sends itself once the composer has loaded. */
  autoStart?: boolean;
  /** The composer took that start. */
  onAutoStart?: () => void;
  taskAttention?: TaskAttention;
}) {
  // Home and the Tasks page remount on every tab switch; the last list paints the first frame, and
  // the mount still re-reads it.
  const availability = useAgentAvailability(workspaceId);
  const seed = `agent-tasks:${workspaceId}`;
  const [tasks, updateTasks] = useState<AgentTaskDto[]>(() => getCached<AgentTaskDto[]>(seed) ?? []);
  const latestTaskChange = useRef(0);
  const setTasks = useCallback((update: React.SetStateAction<AgentTaskDto[]>) => {
    latestTaskChange.current = performance.now();
    updateTasks(update);
  }, []);
  const acceptTaskRead = useCallback((found: AgentTaskDto[], startedAt: number) => {
    // A read begun before a local create, archive or delete cannot undo that result.
    if (startedAt < latestTaskChange.current) return;
    latestTaskChange.current = startedAt;
    updateTasks(current => {
      const local = new Map(current.map(task => [task.id, task]));
      const next = found.map(task => {
        const previous = local.get(task.id);
        return previous !== undefined && previous.version > task.version ? previous : task;
      });
      return JSON.stringify(current) === JSON.stringify(next) ? current : next;
    });
  }, []);
  const [loading, setLoading] = useState(() => getCached(seed) === undefined);
  const [error, setError] = useState<string | null>(null);
  const [catalog, setCatalog] = useState<ModelSettingsDto | null>(null);
  const [laneId, setLaneId] = useState(initialLaunch?.laneId ?? INTERACTIVE_LANE_ID);
  const [mcpServerIds, setMcpServerIds] = useState<string[]>([]);
  const [selection, setSelection] = useState<TaskModelSelection | null>(null);
  const [draft, setDraft] = useState(initialDraft ?? (sourceJira === null ? '' : `Implement ${sourceJira.key}: ${sourceJira.title}`));
  const [reference, setReference] = useState<ComposerReference | null>(null);
  const [about, setAbout] = useState<About | null>(null);
  const changeDraft = useCallback((value: string) => {
    setDraft(value);
    setReference(current => referenceDraft(value, current) === null ? null : current);
    // A file whose chip the user removed is let go of.
    for (const [path, id] of [...pageDrafts.current]) {
      if (value.includes(path)) continue;
      pageDrafts.current.delete(path);
      void bridge().discardPageTextDrafts([id]).catch(() => {});
    }
  }, [bridge]);
  const [issue, setIssue] = useState<DevelopmentIssue | null>(null);
  const [sourceLoading, setSourceLoading] = useState(sourceIssueNumber !== null);
  const [sourceError, setSourceError] = useState<string | null>(null);
  const sourceRequest = useRef(0);
  const sourceTitle = useRef<string | null>(null);
  const itemLaunch = initialLaunch && 'itemSettings' in initialLaunch ? initialLaunch : undefined;
  const direct = initialLaunch === undefined && sourceIssueNumber === null && sourceJira === null && workItemId === undefined && !autoStart;
  const previous = useMemo(() => direct ? lastTaskStart(workspaceId) : undefined, [direct, workspaceId]);
  const initialAutomation = itemLaunch?.automation;
  const [automation, setAutomation] = useState<DevelopmentAutomationDto | null>(initialAutomation ?? null);
  const [savedAutomation, setSavedAutomation] = useState<DevelopmentAutomationDto | null>(null);
  const [automationError, setAutomationError] = useState<string | null>(null);
  const [images, setImages] = useState<DraftImage[]>([]);
  const [operation, setOperation] = useState<'attachment' | 'sending' | null>(null);
  const [startup, setStartup] = useState<AgentTaskStartupPhase | null>(null);
  const [autoStarting, setAutoStarting] = useState(autoStart);
  const busy = operation !== null;
  const busyRef = useRef(false);
  const imagesRef = useRef<DraftImage[]>([]);
  const mountedRef = useRef(true);
  const creationScope = useRef(0);
  const activeRef = useRef(active);
  useLayoutEffect(() => { activeRef.current = active; }, [active]);
  const clearImages = useCallback(() => {
    const current = imagesRef.current;
    imagesRef.current = [];
    current.forEach((image) => URL.revokeObjectURL(image.url));
    if (current.length > 0) void bridge().discardAgentDraftAttachments(current.map((image) => image.id)).catch(() => {});
  }, [bridge]);
  useLayoutEffect(() => {
    mountedRef.current = true;
    creationScope.current += 1;
    busyRef.current = false;
    setOperation(null);
    setStartup(null);
    setMcpServerIds([]);
    return () => { mountedRef.current = false; creationScope.current += 1; clearImages(); };
  }, [clearImages, workspaceId]);

  const submissionRef = useRef<TaskCreationTracker | null>(null);
  if (submissionRef.current === null) submissionRef.current = createTaskCreationTracker();
  const submissions = submissionRef.current;

  const applyCatalog = useCallback((settings: ModelSettingsDto) => {
    setCatalog(settings);
    // A prepared start must keep its explicit agent even when the provider needs setup.
    if (initialLaunch !== undefined) {
      const offered = settings.providers.some(candidate => candidate.id === initialLaunch.laneId);
      setLaneId(initialLaunch.laneId);
      setSelection(offered ? { model: initialLaunch.model, effort: initialLaunch.effort } : null);
      return;
    }
    const { laneId, model, effort, serviceTier } = launchDefaults(settings, workspaceId, previous?.agent);
    setLaneId(laneId);
    setSelection(model === '' ? null : { model, effort, serviceTier });
  }, [initialLaunch, previous, workspaceId]);

  const selectionMissing = selection === null;
  useEffect(() => {
    if (availability.settings === null) return;
    if (selectionMissing) applyCatalog(availability.settings);
    else setCatalog(availability.settings);
  }, [applyCatalog, availability.settings, selectionMissing]);

  useEffect(() => {
    let active = true;
    const startedAt = performance.now();
    bridge().listAgentTasks(workspaceId)
      .then((found) => {
        if (!active) return;
        acceptTaskRead(found, startedAt);
        setError(null);
      })
      .catch((failure: unknown) => {
        if (!active) return;
        setError(failure instanceof Error ? failure.message : 'Unable to list agent tasks');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => { active = false; };
  }, [acceptTaskRead, bridge, workspaceId]);

  const polledTasks = taskAttention?.tasks;
  const taskReadStartedAt = taskAttention?.readStartedAt[workspaceId];
  useEffect(() => {
    if (taskReadStartedAt === undefined || polledTasks === undefined) return;
    acceptTaskRead(polledTasks.filter(entry => entry.workspace.id === workspaceId).map(entry => entry.task), taskReadStartedAt);
  }, [acceptTaskRead, polledTasks, taskReadStartedAt, workspaceId]);

  useEffect(() => {
    // A failed read leaves nothing worth painting on the next visit.
    if (!loading && error === null) setCached(seed, tasks);
  }, [error, loading, seed, tasks]);

  useEffect(() => {
    let active = true;
    bridge().getModelSettings(workspaceId)
      .then((settings) => {
        if (!active) return;
        applyCatalog(settings);
      })
      // The blocker below reports an unusable catalog on its own; a decided start has nothing to send with.
      .catch(() => { if (active) setAutoStarting(false); });
    return () => { active = false; };
  }, [applyCatalog, bridge, workspaceId]);

  useEffect(() => {
    let active = true;
    // A confirmed task already has automation. Only the composer's Reset action needs the saved default.
    void bridge().getDevelopmentAutomation().then(value => {
      if (!active) return;
      setSavedAutomation(value);
      if (!initialAutomation) setAutomation(previous ? { ...value, level: previous.level } : value);
    }).catch(() => {
      if (active && !initialAutomation) setAutomationError('Unable to load automation settings. Reopen this page to try again.');
    });
    return () => { active = false; };
  }, [bridge, workspaceId, initialAutomation, previous]);

  const refreshIssue = useCallback(async () => {
    if (sourceIssueNumber === null) return;
    const request = ++sourceRequest.current;
    setSourceLoading(true);
    setSourceError(null);
    try {
      const updated = await bridge().fetchWorkspaceIssue(workspaceId, sourceIssueNumber);
      if (!mountedRef.current || request !== sourceRequest.current) return;
      if (updated === null) throw new Error('Issue is no longer available locally. Refresh the workspace issues before starting development.');
      if (updated.developmentTask != null && updated.developmentTask.taskId !== replaces) {
        notifyIssueDevelopmentChanged(updated.id);
        window.location.hash = workspaceAgentTaskRoute(updated.developmentTask.workspaceId, updated.developmentTask.taskId);
        return;
      }
      const previousTitle = sourceTitle.current;
      setDraft(current => current === '' || current === `Implement ${previousTitle}` ? `Implement ${updated.title}` : current);
      sourceTitle.current = updated.title;
      setIssue(updated);
    }
    catch (failure) {
      if (mountedRef.current && request === sourceRequest.current) {
        setSourceError(errorMessage(failure));
      }
    }
    finally { if (mountedRef.current && request === sourceRequest.current) setSourceLoading(false); }
  }, [bridge, replaces, sourceIssueNumber, workspaceId]);

  useEffect(() => {
    void refreshIssue();
    return () => { sourceRequest.current += 1; };
  }, [refreshIssue]);

  const provider = catalog?.providers.find((candidate) => candidate.id === laneId) ?? null;
  const deepSeek = isDeepSeekKeyLane(laneId);
  const models: ModelOptionDto[] = provider?.models ?? [];
  const imagesAccepted = !deepSeek && acceptsImages(models, selection?.model, provider?.capabilities ?? null);
  const blocker = (sourceLoading ? 'Loading issue…' : sourceError)
    ?? (sourceJira?.status.category === 'done' ? 'This ticket is done. Reopen it in Jira before starting new development.' : null)
    ?? (sourceJira?.isEpic || sourceJira?.hasChildren ? 'Choose a leaf ticket to start development.' : null)
    ?? (issue?.isEpic ? 'Epics organize work and cannot start development. Unmark this issue as an Epic to run it.' : null)
    ?? creationBlocker(catalog, laneId, selection)
    ?? automationError
    ?? (automation === null ? 'Loading automation settings…' : null)
    ?? (images.length > 0 && !imagesAccepted ? 'Choose a model that accepts images or remove the images.' : null);

  const selectProvider = useCallback((nextLaneId: string) => {
    const next = catalog?.providers.find((candidate) => candidate.id === nextLaneId);
    if (next === undefined || !providerAvailable(next.readiness)) return;
    setLaneId(next.id);
    const defaults = laneDefaults(catalog?.providers ?? [], next.id);
    setSelection(defaults.model === '' ? null : { model: defaults.model, effort: defaults.effort || null });
    setError(null);
  }, [catalog]);

  const removeImage = useCallback((id: string) => {
    if (busyRef.current) return;
    const removed = imagesRef.current.find((image) => image.id === id);
    if (removed === undefined) return;
    URL.revokeObjectURL(removed.url);
    imagesRef.current = imagesRef.current.filter((image) => image.id !== id);
    setImages(imagesRef.current);
    void bridge().discardAgentDraftAttachments([id]).catch(() => {});
  }, [bridge]);

  // A file, or long text a web page attached, waits in main by id until the task exists; its line in the draft names the file it becomes.
  const pageDrafts = useRef(new Map<string, string>());
  const clearPageDrafts = useCallback(() => {
    const ids = [...pageDrafts.current.values()];
    pageDrafts.current.clear();
    if (ids.length > 0) void bridge().discardPageTextDrafts(ids).catch(() => {});
  }, [bridge]);
  useEffect(() => clearPageDrafts, [clearPageDrafts]);
  const addInput = useCallback((input: NewTaskInput): void => {
    if (input.images.length > 0 && !imagesAccepted) {
      void bridge().discardAgentDraftAttachments(input.images.map(image => image.id)).catch(() => {});
      void bridge().discardPageTextDrafts(input.pageIds).catch(() => {});
      setError('This model can\'t read pictures, so nothing was added. Choose a model that can, or describe what you see.');
      return;
    }
    const added = input.images.map((image) => ({
      id: image.id, name: image.name, url: URL.createObjectURL(new Blob([new Uint8Array(image.bytes)], { type: image.mediaType })),
    }));
    imagesRef.current = [...imagesRef.current, ...added];
    setImages(imagesRef.current);
    const files = splitPages(input.text).pages.flatMap(page => savedPath(page) ?? []);
    files.forEach((path, index) => { if (input.pageIds[index] !== undefined) pageDrafts.current.set(path, input.pageIds[index]); });
    setDraft(current => [current, input.text].filter(Boolean).join('\n\n'));
    setError(null);
  }, [bridge, imagesAccepted]);
  usePreparedNewTaskInput(sourceIssueNumber === null && sourceJira === null && workItemId === undefined ? workspaceId : null, addInput);
  const attach = useCallback(async (source: 'picker' | 'clipboard' = 'picker') => {
    if (busyRef.current || source === 'clipboard' && !imagesAccepted) return;
    busyRef.current = true;
    setOperation('attachment');
    try {
      const input: NewTaskInput = source === 'clipboard' ? { images: await bridge().pasteAgentDraftAttachments(), text: '', pageIds: [] }
        : await bridge().pickAgentDraftAttachments(imagesAccepted);
      if (mountedRef.current) addInput(input);
      else {
        void bridge().discardAgentDraftAttachments(input.images.map(image => image.id)).catch(() => {});
        void bridge().discardPageTextDrafts(input.pageIds).catch(() => {});
      }
    }
    catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Unable to add files');
    }
    finally {
      busyRef.current = false;
      setOperation(null);
    }
  }, [addInput, bridge, imagesAccepted]);

  const create = useCallback(async () => {
    if (busyRef.current || selection === null || automation === null || blocker !== null || draft.trim() === '') return;
    const message = withAbout(about, draft.trim());
    const scope = creationScope.current;
    const isCurrent = () => mountedRef.current && creationScope.current === scope;
    busyRef.current = true;
    setOperation('sending');
    setError(null);
    const request = submissions.requestFor(workspaceId, message, laneId, {
      ...(mcpServerIds.length ? { mcpServerIds } : {}),
      model: selection.model,
      effort: selection.effort,
      permissionPolicy: 'AUTO',
      serviceTier: selection.serviceTier ?? null,
      developmentAutomation: automation,
    }, images.map((image) => image.id), automation, issue === null ? undefined : {
      issueId: issue.id, number: issue.number, updatedAt: issue.updatedAt, ...(replaces === undefined ? {} : { replaces }),
    }, sourceJira === null ? undefined : {
      connectionId: sourceJira.connectionId, cloudId: sourceJira.cloudId, issueId: sourceJira.id,
      key: sourceJira.key, title: sourceJira.title, body: sourceJira.body, updatedAt: sourceJira.updatedAt, ...(replaces === undefined ? {} : { replaces }),
    }, workItemId, itemLaunch?.itemSettings, itemLaunch?.browserNotes);
    const pageIds = splitPages(message).pages.flatMap(page => pageDrafts.current.get(savedPath(page) ?? '') ?? []);
    const sent = pageIds.length === 0 ? request : { ...request, draftPageIds: pageIds };
    // The create call blocks until the first turn is running; the backend names the step it is in meanwhile.
    let watching = true;
    const watch = setInterval(() => {
      bridge().getAgentTaskStartup(request.taskId)
        .then((progress) => { if (watching && isCurrent()) setStartup(progress.phase); })
        .catch(() => {});
    }, STARTUP_POLL_MS);
    const acceptCreatedTask = (task: AgentTaskDto) => {
      submissions.settled(request.taskId);
      if ((direct || itemLaunch) && task.id === request.taskId && task.workspaceId === workspaceId) {
        rememberTaskStart({ ...itemLaunch, workspaceId, laneId, ...selection, automation });
      }
      if (issue !== null) {
        if (task.issueSource !== null && task.issueSource !== undefined) recordAttentionAction(issueAttentionKey(task.issueSource.repo, task.issueSource.number, task.workspaceId), 'prompt');
        notifyIssueDevelopmentChanged(issue.id);
      }
      if (sourceJira !== null) notifyJiraChanged();
      // The work's new attempt shows wherever its work is read.
      if (workItemId !== undefined) window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspaceId }));
      // The backend finishes its accepted request even after the user leaves its composer.
      if (!isCurrent()) return;
      if (task.workspaceId === workspaceId) setTasks((current) => [task, ...current.filter((existing) => existing.id !== task.id)]);
      setDraft('');
      setReference(null);
      setAbout(null);
      // A retained Tasks composer keeps the accepted settings, but each task needs its own grants and attachments.
      if (!direct) setAutomation(savedAutomation);
      setMcpServerIds([]);
      clearImages();
      clearPageDrafts();
      setImages([]);
      setError(null);
      if (!activeRef.current) return;
      if (onOpenCreatedTask !== undefined) onOpenCreatedTask(task);
      else onOpenTask(task.id);
    };
    try {
      // Creation and its first turn are one replay-safe backend operation.
      acceptCreatedTask(await bridge().createAgentTask(sent));
    }
    catch (failure) {
      const unavailable = agentProviderUnavailableFrom(failure);
      if (unavailable !== null) {
        if (!isCurrent()) return;
        setError(`${laneLabel(unavailable.laneId)} could not start. Choose another provider or check its settings.`);
        // Refresh readiness without replacing a provider the user selects while the read is pending.
        void bridge().getModelSettings(workspaceId)
          .then(settings => { if (isCurrent()) setCatalog(settings); })
          .catch(() => {});
        return;
      }
      if (isCurrent()) setError(unconfirmedRequest(failure) ? CHECKING_ACCEPTANCE : failure instanceof Error ? failure.message : 'Unable to create the agent task');
      // The retained request makes the same click safe when the backend answer was lost.
      try {
        // A failed IPC answer is ambiguous. Replaying the whole composite request is what finishes
        // a task that persisted just before a crash; task existence alone does not prove its first
        // turn was accepted.
        acceptCreatedTask(await bridge().createAgentTask(sent));
      }
      catch {
        // Still unresolved: keep the exact request for a safe retry.
        if (isCurrent()) setError(failure instanceof Error ? failure.message : 'Unable to create the agent task');
      }
    }
    finally {
      watching = false;
      clearInterval(watch);
      if (isCurrent()) {
        setStartup(null);
        busyRef.current = false;
        setOperation(null);
      }
    }
  }, [about, blocker, bridge, clearImages, clearPageDrafts, draft, images, issue, sourceJira, laneId, onOpenCreatedTask, onOpenTask, replaces, savedAutomation, selection, submissions,
    automation, setTasks, workItemId, workspaceId, mcpServerIds, itemLaunch, direct]);

  // A decided start reaches the composer that opens for it, or one already open on the same work; saying it was taken keeps a composer
  // opened later from sending it again.
  useEffect(() => {
    if (!autoStart) return;
    setAutoStarting(true);
    onAutoStart?.();
  }, [autoStart, onAutoStart]);
  // A decided start is sent once, when the catalog, the automation settings and the source have loaded. Whatever is in its way then
  // leaves the draft with the user, so a later change such as another provider never sends it.
  useEffect(() => {
    if (!autoStarting || catalog === null || sourceLoading || (automation === null && automationError === null)) return;
    setAutoStarting(false);
    // An issue that already has a task opens that task instead, and leaves this composer without its source.
    if (blocker === null && (sourceIssueNumber === null || issue !== null)) void create();
  }, [autoStarting, automationError, blocker, catalog, create, issue, sourceIssueNumber, sourceLoading, automation]);

  const workItem = useTaskWorkItem(workspaceId, { itemId: workItemId });
  return {
    /** Everything TaskComposer needs, so a screen spreads it instead of re-listing eighteen props. */
    composer: {
      workspaceId,
      laneId,
      providers: catalog?.providers ?? [],
      models,
      selection,
      draft,
      reference,
      onReferenceChange: setReference,
      about,
      onAboutChange: setAbout,
      sourceAttachment: <TaskSourceAttachment workspaceId={workspaceId} workItem={workItem} jira={sourceJira && { ...sourceJira, issueId: sourceJira.id }}
        issue={issue && {
          number: issue.number, title: issue.title, body: issue.body, url: issue.htmlUrl,
          repo: repository ?? new URL(issue.htmlUrl).pathname.split('/').slice(1, 3).join('/'),
        }} onRefresh={busy ? undefined : () => { void refreshIssue(); }} refreshing={sourceLoading} />,
      blocker,
      busy,
      attaching: operation === 'attachment',
      images,
      automation: automation === null ? null : <AutomationControl value={automation} defaultValue={savedAutomation ?? undefined}
        disabled={busy} onChange={setAutomation} />,
      onAttach: () => { void attach(); },
      onPasteImages: () => { void attach('clipboard'); },
      onRemoveImage: removeImage,
      onDraftChange: changeDraft,
      mcpServerIds,
      onSelectMcpServers: setMcpServerIds,
      onSelectProvider: selectProvider,
      onSelectModel: (model: string, effort: string | null, serviceTier: string | null) => setSelection({ model, effort, serviceTier }),
      onCreate: () => { void create(); },
    },
    workItem,
    tasks,
    setTasks,
    loading,
    error,
    /** A decided start is waiting for the composer to load; its page can show the task starting already. */
    autoStarting,
    startup,
  };
}

/** The creation steps in backend order; the image step exists only when images were attached, and the sign-in only while it waits. */
const STARTUP_STEPS: { phase: AgentTaskStartupPhase; withImages?: true; whileCurrent?: true; label: (provider: string) => string }[] = [
  { phase: 'PROVIDER', label: (provider) => `Checking that ${provider} is installed and signed in` },
  { phase: 'REPOSITORY', label: () => 'Fetching the latest commits' },
  { phase: 'NAMING', label: () => 'Naming task and branch' },
  { phase: 'WORKTREE', label: () => 'Creating the task branch and worktree' },
  { phase: 'ATTACHMENTS', withImages: true, label: () => 'Storing the attached images' },
  { phase: 'SIGN_IN', whileCurrent: true, label: () => 'Waiting for your sign-in in the browser' },
  { phase: 'SESSION', label: (provider) => `Starting ${provider} and sending your message` },
];

/** One reported phase places every step: earlier ones are done, later ones pending, none current before the first report. */
export function startupSteps(
  phase: AgentTaskStartupPhase | null,
  provider: string,
  withImages: boolean,
): { label: string; state: 'done' | 'current' | 'pending' }[] {
  const steps = STARTUP_STEPS.filter((step) => (withImages || step.withImages === undefined) && (step.whileCurrent === undefined || step.phase === phase));
  const at = steps.findIndex((step) => step.phase === phase);
  return steps.map((step, index) => ({
    label: step.label(provider),
    state: at !== -1 && index < at ? 'done' : index === at ? 'current' : 'pending',
  }));
}

/** The first message is visible while the existing create-and-start request is in flight. */
export function StartingAgentTask({ draft, images, laneId, providers, models, selection, startup = null, error = null, workItem, sourceAttachment }: {
  draft: string;
  images: DraftImage[];
  laneId: string;
  providers: ModelProviderDto[];
  models: ModelOptionDto[];
  selection: TaskModelSelection | null;
  startup?: AgentTaskStartupPhase | null;
  error?: string | null;
  workItem?: TaskWorkItem | null;
  sourceAttachment?: React.ReactNode;
}): React.JSX.Element {
  const provider = providers.find((candidate) => candidate.id === laneId)?.label ?? laneLabel(laneId);
  const model = models.find((candidate) => candidate.id === selection?.model);
  const steps = startupSteps(startup, provider, images.length > 0);
  const current = steps.find(step => step.state === 'current');
  const { words, pages } = splitPages(draft.trim());
  const pictureNames = new Set(pages.flatMap(page => page.kind === 'picture' ? [page.name] : []));
  const shownImages = images.filter(image => !pictureNames.has(image.name));
  const attachments = shownImages.length > 0 && <div className="agt-user__files">
    {shownImages.map(image => <ImageAttachment key={image.id} url={image.url} name={image.name} />)}
  </div>;
  return (
    <div className="agt-screen">
      <TaskHeader title="New task" status={<>
        <span className="agt-state is-running">Starting</span>
        <span className="agt-mono agt-meta">
          <ProviderIcon id={laneId} size={12} /> {provider} · {displayModelName(model?.name ?? selection?.model ?? '')}{selection?.effort ? ` · ${selection.effort}` : ''}
        </span>
      </>} />
      {error !== null && <div className="agt-notice" role="alert">{error}</div>}
      <div className="agt-transcript" aria-label="Starting task conversation">
        <div>
          <div className="agt-user">
            <WorkItemPrompt source={workItem} attachments={attachments}>
              <div className="agt-user__bubble">
                <PageChips pages={pages} thumbnail={name => images.find(image => image.name === name)?.url} />
                {attachments}
                {words !== '' && <div><PickedText text={words} /></div>}
              </div>
            </WorkItemPrompt>
          </div>
          <details className="agt-act agt-starting">
            <summary className="agt-act__fold">
              <Chevron />
              <span role="status">{error === CHECKING_ACCEPTANCE ? 'Checking acceptance…' : <>Starting task…{current && ` ${current.label}`}</>}</span>
            </summary>
            <ol className="agt-act__body agt-starting-steps" aria-label="Task startup steps">
              {steps.map((step) => (
                <li key={step.label} className={`agt-starting-step is-${step.state}`}>
                  <span className={`agt-icon${step.state === 'current' ? ' is-running' : step.state === 'done' ? ' is-ok' : ''}`} aria-hidden="true">
                    {step.state === 'current' ? <span className="sh-spinner is-spinning"><LoaderCircle className="agt-spin" /></span> : step.state === 'done' ? <Check /> : <Circle />}
                  </span>
                  <span>{step.label}</span>
                </li>
              ))}
            </ol>
          </details>
        </div>
      </div>
      <div className="agt-bottom">
        {sourceAttachment}
        <div className="agt-compose-dock is-task">
          <Composer variant="thin" aria-label="Message agent" placeholder="Waiting for task to start…" disabled busy
            onSubmit={() => {}} submitEnabled={false} />
        </div>
      </div>
    </div>
  );
}

const NO_TASK_ATTENTION: TaskAttention = { items: [], tasks: [], readStartedAt: {}, activity: {}, refresh: () => {} };

/** How often Home and Tasks re-read workflow activity. */
const WORK_POLL_MS = 5000;

type WorkspaceWork = { reviews: AgentReviewDto[]; executions: CherryPickExecution[]; runs: CiAutofixRunDto[]; failed: string[] };

const NO_WORK: WorkspaceWork = { reviews: [], executions: [], runs: [], failed: [] };

/**
 * The workspace's workflow runs, re-read while the page is visible. A source
 * that cannot be read keeps its last answer and is named until a read succeeds again.
 */
export function useWorkspaceWork(workspaceId: string, bridge: () => AgentBridgePort): WorkspaceWork {
  const seed = `task-work:${workspaceId}`;
  const [work, setWork] = useState<WorkspaceWork>(() => getCached<WorkspaceWork>(seed) ?? NO_WORK);
  useEffect(() => {
    let active = true;
    let reviewsEtag: string | null = null;
    const read = () => {
      const port = bridge();
      // ponytail: every list on every tick; per-source change events if these reads ever show up.
      // Reviews carry their runs' evidence, so an unchanged list comes back as null instead of megabytes.
      const reviews: Promise<AgentReviewDto[] | null> = port.listAgentReviewsIfChanged
        ? port.listAgentReviewsIfChanged(workspaceId, reviewsEtag).then((read) => { reviewsEtag = read.etag; return read.reviews; })
        : port.listAgentReviews?.(workspaceId) ?? Promise.resolve([]);
      return Promise.allSettled([
        reviews,
        port.listCherryPickExecutions?.(200) ?? Promise.resolve([]),
        port.listCiAutofixRuns?.(100) ?? Promise.resolve([]),
      ]).then(([reviews, executions, runs]) => {
        if (!active) return;
        setWork((last) => {
          const next = {
            reviews: reviews.status === 'fulfilled' ? reviews.value ?? last.reviews : last.reviews,
            executions: executions.status === 'fulfilled' ? executions.value.filter((execution) => execution.workspaceId === workspaceId) : last.executions,
            runs: runs.status === 'fulfilled' ? runs.value.filter((run) => run.workspaceId === workspaceId) : last.runs,
            failed: [reviews.status === 'rejected' ? 'reviews' : null, executions.status === 'rejected' ? 'cherry-picks' : null,
              runs.status === 'rejected' ? 'CI fixes' : null]
              .filter((name): name is string => name !== null),
          };
          // Most ticks read what is shown; a new object would re-render the whole task list.
          const same = (a: unknown, b: unknown) => a === b || JSON.stringify(a) === JSON.stringify(b);
          return same(next.reviews, last.reviews) && same(next.executions, last.executions) && same(next.runs, last.runs)
            && same(next.failed, last.failed) ? last : next;
        });
      });
    };
    const stop = pollVisible(read, WORK_POLL_MS);
    return () => { active = false; stop(); };
  }, [bridge, workspaceId]);
  useEffect(() => { setCached(seed, work); }, [seed, work]);
  return work;
}

export default function AgentTasksView({
  workspaceId,
  workByTask,
  active,
  repository,
  sourceIssueNumber = null,
  onOpenCreatedTask,
  bridge: explicitBridge,
  onOpenTask,
  onOpenReview,
  onOpenReviewWorkspace,
  onOpenCherryPick,
  onOpenPullRequest,
  onNewItem,
  taskAttention = NO_TASK_ATTENTION,
  onOpenSettings,
  launch,
  mcpServerId, mcpDraft, mcpAbout, onMcpLaunchTaken,
  initialDraft,
  replaces,
  workItemId,
  autoStart,
  onAutoStart,
  backports = true,
}: AgentTasksViewProps): React.JSX.Element {
  // Resolved when used, not when rendered: a static render has no window to reach.
  const live = useCallback((): AgentBridgePort => explicitBridge ?? window.bridge, [explicitBridge]);
  const creation = useAgentTaskCreation({ workspaceId, repository, initialLaunch: launch, bridge: live, onOpenTask, sourceIssueNumber, onOpenCreatedTask, initialDraft, replaces,
    workItemId, autoStart, onAutoStart, taskAttention, active });
  const { onSelectMcpServers, onDraftChange, onAboutChange } = creation.composer;
  useEffect(() => {
    if (active === false || (!mcpServerId && !mcpDraft && !mcpAbout) || autoStart || sourceIssueNumber != null) return;
    if (mcpServerId) onSelectMcpServers(ids => ids.includes(mcpServerId) ? ids : [...ids, mcpServerId]);
    if (mcpDraft) onDraftChange(mcpDraft);
    if (mcpAbout) onAboutChange(mcpAbout);
    onMcpLaunchTaken?.();
  }, [active, autoStart, sourceIssueNumber, mcpServerId, mcpDraft, mcpAbout, onMcpLaunchTaken, onSelectMcpServers, onDraftChange, onAboutChange]);
  const { tasks, setTasks } = creation;
  const tasksRef = useRef(tasks);
  tasksRef.current = tasks;
  // One task at a time: each answer carries the version the next request must echo, and the list
  // reflects what actually happened when one of a batch fails.
  const archive = useCallback(async (ids: string[], archived: boolean) => {
    for (const id of ids) {
      const current = tasksRef.current.find((task) => task.id === id);
      if (current === undefined) continue;
      const updated = await live().archiveAgentTask(id, workspaceId, current.version, archived);
      setTasks((list) => list.map((task) => (task.id === id ? updated : task)));
    }
  }, [live, setTasks, workspaceId]);
  const remove = useCallback(async (ids: string[]) => {
    for (const id of ids) {
      await live().deleteAgentTask(id, workspaceId);
      setTasks((list) => list.filter((task) => task.id !== id));
    }
  }, [live, setTasks, workspaceId]);
  const changes = useTaskChanges(workspaceId, tasks, live);
  const work = useWorkspaceWork(workspaceId, live);
  const items = useMemo(() => {
    // A delivering cherry-pick runs its own CI rounds and shows them inside its task.
    const owned = new Set(work.executions.flatMap((execution) => execution.lifecycle.ciRunIds));
    return [
      ...work.reviews.map(reviewItem),
      ...work.executions.map(cherryPickItem),
      ...latestCiRuns(work.runs.filter((run) => !owned.has(run.id))).map(ciFixItem),
    ];
  }, [work]);
  const openItem = useCallback((item: TaskListItem) => {
    const { review, execution, run } = item;
    if (review !== null) onOpenReview(review);
    else if (execution !== null) onOpenCherryPick?.(execution);
    else if (run !== null) {
      // A CI fix is followed where it started: the development task, or the cherry-pick that delivered its pull request.
      const delivery = work.executions.find((candidate) => candidate.delivery?.pullRequestNumber === run.pullRequestNumber);
      if (run.parentTaskId !== null) onOpenTask(run.parentTaskId);
      else if (delivery !== undefined) onOpenCherryPick?.(delivery);
      else onOpenPullRequest?.(run.pullRequestNumber, run.repository);
    }
  }, [onOpenCherryPick, onOpenPullRequest, onOpenReview, onOpenTask, work.executions]);
  const error = creation.error ?? (work.failed.length === 0 ? null : `Could not read ${work.failed.join(', ')}; trying again.`);
  return (
    <AgentTaskList
      workItem={creation.workItem}
      workByTask={workByTask}
      repository={repository}
      backports={backports}
      {...creation.composer}
      busy={creation.composer.busy || creation.autoStarting}
      tasks={tasks}
      items={items}
      activity={taskAttention.activity}
      changes={changes}
      loading={creation.loading}
      error={error}
      startup={creation.startup}
      onOpenTask={onOpenTask}
      onOpenItem={openItem}
      onOpenReviewWorkspace={onOpenReviewWorkspace}
      onNewItem={onNewItem}
      onOpenSettings={onOpenSettings}
      onArchive={archive}
      onDelete={remove}
    />
  );
}

/**
 * The composer anchored at the foot of a workspace page, over a fade, under a chip naming the
 * repository new tasks start in. It sticks to the bottom of the page's own scroller, so the last row
 * always scrolls clear of it however tall the draft grows.
 */
export function ComposerDock({ above, children }: { above?: React.ReactNode; children: React.ReactNode }): React.JSX.Element {
  return (
    <div className="agt-dock">
      <div className="agt-dock__inner">{above}{children}</div>
    </div>
  );
}

export type TaskComposerProps = {
  mcpServerIds?: string[];
  onSelectMcpServers?: (ids: string[]) => void;
  workspaceId?: string;
  /** "owner/repo" the task starts in; given where the words can move to another repository's composer instead. */
  repository?: string;
  /** The first message; sending it creates the task and names it until the agent answers. */
  draft: string;
  reference?: ComposerReference | null;
  onReferenceChange?: (reference: ComposerReference | null) => void;
  /** What the first message is about, as a chip; its words go in front of the message when it is sent. */
  about?: About | null;
  onAboutChange?: (about: About | null) => void;
  /** Why creation is unavailable; null when the task can be created. */
  blocker: string | null;
  laneId: string;
  providers: ModelProviderDto[];
  models: ModelOptionDto[];
  selection: TaskModelSelection | null;
  onDraftChange: (draft: string) => void;
  onSelectProvider: (laneId: string) => void;
  onSelectModel: (model: string, effort: string | null, serviceTier: string | null) => void;
  onCreate: () => void;
  onOpenSettings?: () => void;
  automation?: React.ReactNode;
  sourceAttachment?: React.ReactNode;
  images?: DraftImage[];
  busy?: boolean;
  attaching?: boolean;
  onAttach?: () => void;
  onPasteImages?: () => void;
  onRemoveImage?: (id: string) => void;
  /** Asks a leading-@artifacts draft in a new Artifacts conversation instead of creating a task; without it @artifacts is not offered. */
  onAskArtifacts?: (question: string) => Promise<unknown>;
};

/** What follows a leading @artifacts, or null when the draft does not start with it. */
export function artifactsQuestion(draft: string): string | null {
  const match = /^\s*@artifacts(?:\s|$)/i.exec(draft);
  return match === null ? null : draft.slice(match[0].length).trim();
}

/** The card that creates a task: the first message above its provider, automation and model controls. */
export function TaskComposer({
  draft, blocker, laneId, providers, models, selection, onDraftChange, onSelectProvider, onSelectModel, onCreate, onOpenSettings, workspaceId, repository,
  mcpServerIds = [], onSelectMcpServers, images = [], busy = false, attaching = false, onAttach, onPasteImages, onRemoveImage, automation, sourceAttachment, onAskArtifacts,
  backport = false, shortcuts = false, reference = null, onReferenceChange, about = null, onAboutChange,
}: TaskComposerProps & { backport?: boolean; /** Offers the task commands as buttons. */ shortcuts?: boolean }): React.JSX.Element {
  const availability = useAgentAvailability(workspaceId);
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const [asking, setAsking] = useState(false);
  const disabled = busy && !attaching;
  // What web pages attached waits after the words as chips; the field holds only the words.
  const { words, pages } = splitPages(draft);
  const changeWords = (text: string): void => onDraftChange(joinPages(text, pages));
  const pictureNames = new Set(pages.flatMap(page => page.kind === 'picture' ? [page.name] : []));
  const removePage = (page: PageBlock): void => {
    const picture = page.kind === 'picture' ? images.find(image => image.name === page.name) : undefined;
    if (picture !== undefined) onRemoveImage?.(picture.id);
    onDraftChange(joinPages(words, pages.filter(each => each !== page)));
  };
  const selected = onReferenceChange === undefined ? null : referenceDraft(words, reference);
  // The @backport reference shows its title first; then each pick shows its label.
  const changeReferenceDraft = (text: string) => {
    if (selected === null || reference === null) { changeWords(text); return; }
    const edited = editReferenceDraft(text, reference);
    onReferenceChange?.(edited.reference);
    changeWords(edited.draft);
  };
  const picks = usePickedDraft(selected?.text ?? words, changeReferenceDraft, inputRef);
  const visibleDraft = picks.text;
  const changeVisibleDraft = picks.change;
  const removeReference = () => {
    if (selected === null) return;
    onReferenceChange?.(null);
    changeWords(removeReferenceDraft(words, reference));
    requestAnimationFrame(() => {
      inputRef.current?.focus();
      inputRef.current?.setSelectionRange(selected.start, selected.start);
      inputRef.current?.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
    });
  };
  const [mcpOpen, setMcpOpen] = useState(false);
  const suggestions = useTaskSuggestions({ draft: visibleDraft, onDraftChange: changeVisibleDraft, workspaceId, inputRef, disabled, backport,
    artifacts: onAskArtifacts !== undefined, referenceSelected: selected !== null,
    onChooseReference: onReferenceChange === undefined ? undefined : item => onReferenceChange({ item }),
    onOpenMcp: workspaceId && onSelectMcpServers && !busy ? () => setMcpOpen(true) : undefined,
    onPick: picks.pick,
  });
  const question = onAskArtifacts === undefined ? null : artifactsQuestion(words);
  const submit = (): void => {
    if (question === null) onCreate();
    else if (question !== '' && !asking && onAskArtifacts !== undefined) {
      setAsking(true);
      onAskArtifacts(question).then(() => onDraftChange(''), () => {}).finally(() => setAsking(false));
    }
  };
  if (!availability.any && !busy) return <AgentSetupNotice workspaceId={workspaceId} />;
  const imagesAccepted = !isDeepSeekKeyLane(laneId)
    && acceptsImages(models, selection?.model, providers.find((provider) => provider.id === laneId)?.capabilities ?? null);
  const openProviderSettings = (providerId: string): void => {
    if (isDeepSeekKeyLane(providerId)) window.location.hash = settingsRoute('models');
    else onOpenSettings?.();
  };
  /** Copying the whole field takes the full draft behind its reference rather than the text shown. */
  const copyWholeDraft = (event: React.ClipboardEvent<HTMLTextAreaElement>): boolean => {
    if (visibleDraft === words || event.currentTarget.selectionStart !== 0 || event.currentTarget.selectionEnd !== visibleDraft.length) return false;
    event.preventDefault();
    event.clipboardData.setData('text/plain', words);
    return true;
  };
  return (
    <div className="agt-compose-dock">
      {blocker !== null && (
        <div className="agt-compose-blocker" role="status">
          {blocker}
          {(onOpenSettings !== undefined || isDeepSeekKeyLane(laneId)) && (
            <>
              {' '}
              <Button variant="outline" size="sm" type="button" className="agt-action" onClick={() => openProviderSettings(laneId)}>
                Open {isDeepSeekKeyLane(laneId) ? 'Models' : 'workspace'} settings
              </Button>
            </>
          )}
        </div>
      )}
      {sourceAttachment}
      <Composer {...suggestions.inputProps} variant="fat" className="is-new-task" inputRef={inputRef} aria-label="Describe a task" placeholder="Describe a task…"
        value={visibleDraft} disabled={disabled} busy={busy || asking} onSubmit={submit}
        inlineHighlights={[...(selected === null || reference === null ? [] : [{
          start: selected.start, end: selected.end, className: 'agt-compose__reference',
          link: { href: reference.item.url, title: reference.item.title, onOpen: () => { void window.bridge.openInAppBrowser(reference.item.url); } },
        }]), ...picks.highlights]}
        submitEnabled={question !== null ? question !== '' && !busy && !asking : !busy && blocker === null && selection !== null && draft.trim() !== ''}
        submitLabel={question !== null ? 'Ask in Artifacts' : 'Send — creates the task'}
        submitTitle={question !== null ? 'Starts an Artifacts conversation with this question' : 'Sends the first message, which creates the task'}
        header={<>
          <AboutChip about={about} onRemove={() => onAboutChange?.(null)} />
          <PageChips pages={pages} thumbnail={name => images.find(image => image.name === name)?.url} disabled={busy} onRemove={removePage} />
          <ComposerAttachments items={images.filter(image => !pictureNames.has(image.name)).map(image => ({ ...image, preview: <ImageAttachment url={image.url} name={image.name} compact /> }))}
            disabled={busy} onRemove={onRemoveImage} />
          {question !== null && <div className="agt-backport-hint" role="status">
            <strong>Artifacts</strong> · Asks in a new Artifacts conversation, which reads this repository and cannot change it.
          </div>}
          {suggestions.list}
        </>}
        onPaste={event => { cacheJiraLinks(event.clipboardData.getData('text/plain')); pasteImage(event, imagesAccepted && blocker === null && !busy, onPasteImages); }}
        onCopy={copyWholeDraft}
        onCut={event => {
          if (!copyWholeDraft(event)) return;
          onReferenceChange?.(null);
          changeWords('');
        }}
        onKeyDown={event => {
          const caret = event.currentTarget.selectionStart;
          const atEnd = selected !== null && (caret === selected.end || caret === selected.end + 1 && visibleDraft[selected.end] === ' ');
          if (selected !== null && !event.nativeEvent.isComposing && caret === event.currentTarget.selectionEnd
            && (event.key === 'Backspace' && atEnd || event.key === 'Delete' && caret === selected.start)) {
            event.preventDefault();
            removeReference();
          }
          else if (!picks.keyDown(event)) suggestions.inputProps.onKeyDown?.(event);
        }}
        under={<>
          {repository !== undefined && <RepositoryPicker selected={repository} disabled={busy || images.length > 0 || pages.length > 0} onSelect={choice => {
            if (choice === null || choice.name === repository) return;
            if (draft.trim() !== '') prepareNewTaskInput(choice.id, { text: draft, images: [], pageIds: [] });
            onReferenceChange?.(null);
            onDraftChange('');
            window.location.hash = workspaceRoute(choice.id, 'tasks');
          }} />}
          {automation}
          {workspaceId && onSelectMcpServers && question === null && <McpServerPicker workspaceId={workspaceId} laneId={laneId} selected={mcpServerIds} onChange={onSelectMcpServers}
            disabled={busy} open={mcpOpen} onOpenChange={setMcpOpen} />}
        </>}
        end={<ComposerModelControls models={models} model={selection?.model ?? null} effort={selection?.effort} serviceTier={selection?.serviceTier}
          providers={providers} laneId={laneId} onSelectProvider={onSelectProvider} onSelectModel={onSelectModel}
          onOpenSettings={onOpenSettings !== undefined || providers.some(provider => isDeepSeekKeyLane(provider.id)) ? openProviderSettings : undefined}
          disabled={busy} modelLabel="Model and effort for the new task" />}>
        <AddWork draft={visibleDraft} inputRef={inputRef} onDraftChange={changeVisibleDraft} onAttach={onAttach} disabled={busy} />
        {shortcuts && <TaskShortcuts draft={draft} onDraftChange={onDraftChange} disabled={busy} backports={backport} reference={reference} onReferenceChange={onReferenceChange} />}
      </Composer>
    </div>
  );
}

/**
 * What each listed task's checkout holds, by task id. Reading checkouts takes Git a moment each, so a
 * page paints with the last answer and takes the new one when it lands.
 */
export function useTaskChanges(workspaceId: string, tasks: AgentTaskDto[], bridge: () => AgentBridgePort): Record<string, AgentTaskChangesDto> {
  const seed = `agent-task-changes:${workspaceId}`;
  const [changes, setChanges] = useState<Record<string, AgentTaskChangesDto>>(() => getCached(seed) ?? {});
  // Keyed by the ids alone, so archiving a row does not read every checkout again.
  const taskIds = tasks.map((task) => task.id).join(' ');
  useEffect(() => {
    if (taskIds === '') return;
    let active = true;
    // A failed read keeps the last answer; a row without one simply names nothing.
    void bridge().listAgentTaskChanges(workspaceId, taskIds.split(' ')).then((found) => {
      setCached(seed, found);
      if (active) setChanges(found);
    }, () => {});
    return () => { active = false; };
  }, [bridge, seed, taskIds, workspaceId]);
  return changes;
}

type ToastState = { id: number; text: string; undo?: () => void };

/** The type tabs across the Tasks page, each filtering the whole page. */
type TypeTab = 'all' | TaskType | 'linked';
const TYPE_TABS: TypeTab[] = ['all', 'dev', 'review', 'cherry', 'ci', 'linked'];

function inType(item: TaskListItem, type: TypeTab): boolean {
  return type === 'all' || item.type === type;
}

export function AgentTaskList({
  workItem, workByTask, tasks, items = [], activity = {}, loading, error, repository,
  onOpenTask, onOpenItem, onOpenReviewWorkspace, onNewItem, onArchive, onDelete,
  startup = null, now = Date.now(), initialTab = 'active', initialType = 'all', changes = {}, backports = true, ...composer
}: TaskComposerProps & {
  workItem?: TaskWorkItem | null;
  workByTask?: WorkByTask;
  tasks: AgentTaskDto[];
  /** The workspace's reviews, cherry-picks and CI fixes, listed beside its agent tasks. */
  items?: TaskListItem[];
  /** What each agent task last said and waits on, by task id. */
  activity?: Record<string, AgentTaskActivityDto>;
  loading: boolean;
  error: string | null;
  /** "owner/repo" new tasks start in. */
  repository?: string;
  /** Whether the workspace's provider supports backports. */
  backports?: boolean;
  onOpenTask: (taskId: string) => void;
  /** Opens a review, cherry-pick or CI fix. */
  onOpenItem?: (item: TaskListItem) => void;
  /** A review's own conversation, beside its pull request. */
  onOpenReviewWorkspace?: (review: AgentReviewDto) => void;
  /** Goes where a review, cherry-pick or CI fix begins; a development task begins in the composer below. */
  onNewItem?: (type: Exclude<TaskType, 'dev'>) => void;
  /** Shelves or restores the tasks; the caller updates its list as each answer arrives. */
  onArchive?: (ids: string[], archived: boolean) => Promise<void>;
  /** Removes the tasks for good; the caller drops each from its list as it goes. */
  onDelete?: (ids: string[]) => Promise<void>;
  /** Which creation step the in-flight create request is in, for the starting screen. */
  startup?: AgentTaskStartupPhase | null;
  /** The clock the day groups are drawn against. */
  now?: number;
  initialTab?: TaskTab;
  initialType?: TypeTab;
  /** What each task's checkout holds, by task id, for tasks without a pull request to name. */
  changes?: Record<string, AgentTaskChangesDto>;
}): React.JSX.Element {
  const { workspaceId, draft, images = [], laneId, providers, models, selection, busy = false, attaching = false } = composer;
  const availability = useAgentAvailability(workspaceId);
  const linked = useLinkedWorkspaceWork(workspaceId);
  const [tab, setTab] = useState<TaskTab>(initialTab);
  const [type, setType] = useState<TypeTab>(initialType);
  const [selected, setSelected] = useState<string[]>([]);
  const [confirm, setConfirm] = useState<AgentTaskDto[] | null>(null);
  const [deleting, setDeleting] = useState(false);
  const [toast, setToast] = useState<ToastState | null>(null);
  const toastId = useRef(0);
  const selecting = selected.length > 0;

  useEffect(() => {
    if (!selecting) return;
    const onKey = (event: KeyboardEvent): void => { if (event.key === 'Escape') setSelected([]); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [selecting]);

  if (busy && !attaching) return <StartingAgentTask {...{ draft, images, laneId, providers, models, selection, startup, error, workItem }} sourceAttachment={composer.sourceAttachment} />;

  const active = tab === 'active';
  const linkedShelf = linked.links.filter(work => work.archived === !active);
  const archivedCount = tasks.filter(taskArchived).length;
  // Only agent tasks archive; reviews, cherry-picks and CI fixes stay on the active shelf.
  const shelf = [
    ...tasks.filter((task) => taskArchived(task) === !active)
      .map((task) => developmentItem(task, activity[task.id] ?? null, changes[task.id] ?? null, providers, workByTask?.get(task.id))),
    ...(active ? items : []),
  ];
  const visible = shelf.filter((item) => inType(item, type));
  const { today, todayDate, groups } = groupTaskList(visible, now);
  const visibleTasks = visible.flatMap((item) => (item.task === null ? [] : [item.task]));
  const selectedTasks = selected.map((id) => visibleTasks.find((task) => task.id === id)).filter((task): task is AgentTaskDto => task !== undefined);
  const selectionRunning = selectedTasks.some(taskBusy);
  const you = viewerInitials(getCached<UserProfileDto>(ATTENTION_SEED.profile));

  const showToast = (text: string, undo?: () => void): void => {
    toastId.current += 1;
    setToast({ id: toastId.current, text, undo });
  };
  const switchTab = (next: TaskTab): void => {
    setTab(next);
    setSelected([]);
  };
  const switchType = (next: TypeTab): void => {
    setType(next);
    setSelected([]);
  };
  const toggle = (id: string): void => {
    setSelected((current) => (current.includes(id) ? current.filter((other) => other !== id) : [...current, id]));
  };
  const describe = (ids: string[]): string => (
    ids.length === 1 ? `“${tasks.find((task) => task.id === ids[0])?.title ?? ''}”` : `${ids.length} tasks`
  );
  const archive = (ids: string[], archived: boolean, undoable = true): void => {
    if (onArchive === undefined || ids.length === 0) return;
    const what = describe(ids);
    setSelected([]);
    onArchive(ids, archived)
      .then(() => showToast(`${archived ? 'Archived' : 'Restored'} ${what}`, undoable ? () => archive(ids, !archived, false) : undefined))
      .catch((failure: unknown) => showToast(`Could not ${archived ? 'archive' : 'restore'} ${what}: ${errorMessage(failure)}`));
  };
  const requestDelete = (ids: string[]): void => {
    const rows = ids
      .map((id) => tasks.find((task) => task.id === id))
      .filter((task): task is AgentTaskDto => task !== undefined && !taskBusy(task));
    if (rows.length > 0) setConfirm(rows);
  };
  const confirmDelete = (): void => {
    if (confirm === null || onDelete === undefined || deleting) return;
    const ids = confirm.map((task) => task.id);
    const what = describe(ids);
    setDeleting(true);
    onDelete(ids)
      .then(() => showToast(`Deleted ${what}`))
      .catch((failure: unknown) => showToast(`Could not delete ${what}: ${errorMessage(failure)}`))
      .finally(() => {
        setDeleting(false);
        setConfirm(null);
        setSelected([]);
      });
  };
  const handlers = (item: TaskListItem): TaskItemHandlers => {
    const { task, review } = item;
    if (task !== null) {
      return {
        now, you, selecting,
        checked: selected.includes(task.id),
        onOpen: () => onOpenTask(task.id),
        onToggle: () => toggle(task.id),
        onArchive: (archived) => archive([task.id], archived),
        onDelete: () => requestDelete([task.id]),
      };
    }
    return {
      now, you, selecting,
      checked: false,
      onOpen: () => onOpenItem?.(item),
      onOpenWorkspace: review === null || onOpenReviewWorkspace === undefined ? undefined : () => onOpenReviewWorkspace(review),
    };
  };
  const startNew = (event: React.MouseEvent<HTMLButtonElement>): void => {
    if (type === 'all' || type === 'dev') {
      event.currentTarget.closest('.agt-page')?.querySelector<HTMLTextAreaElement>('.agt-compose__input')?.focus();
    }
    else if (type !== 'linked') onNewItem?.(type);
  };

  return (
    <div className="agt-tasks-page">
      <div className="agt-page">
        <div className="agt-type-tabs">
          <div className="agt-tasks-head">
            <h1>Tasks</h1>
            <div className="agt-tabs" role="tablist" aria-label="Task lists" onKeyDown={moveTab}>
              {([
                ['active', 'Active', tasks.length - archivedCount + items.length, undefined],
                ['archived', 'Archived', archivedCount, 'Tasks marked complete archive after 7 days. Idle tasks archive based on their pull request status.'],
              ] as const).map(([id, label, count, hint]) => (
                <button
                  key={id}
                  type="button"
                  role="tab"
                  aria-selected={tab === id} tabIndex={tab === id ? 0 : -1}
                  data-task-list={id}
                  title={hint}
                  className={`agt-tab${tab === id ? ' is-active' : ''}`}
                  onClick={() => switchTab(id)}
                >
                  {label}<span className="agt-tab__count">{count}</span>
                </button>
              ))}
            </div>
            {active && (type === 'review' ? availability.review : availability.any) && type !== 'linked' && (
              <button type="button" className="agt-type-new" onClick={startNew}>
                <Plus size={16} aria-hidden="true" />{TASK_TYPES[type === 'all' ? 'dev' : type].newLabel}
              </button>
            )}
          </div>
          <div className="agt-type-tabs__list" role="tablist" aria-label="Task types" onKeyDown={moveTab}>
            {TYPE_TABS.map((key) => {
              const matching = shelf.filter(item => inType(item, key));
              const count = key === 'linked' ? linkedShelf.length : matching.length;
              return <button
                key={key}
                type="button"
                role="tab"
                aria-selected={type === key} tabIndex={type === key ? 0 : -1}
                className={`agt-type-tab${type === key ? ' is-active' : ''}`}
                onClick={() => switchType(key)}
              >
                <span className={`agt-type-tab__icon is-${key}`}>{key === 'linked' ? <Link2 size={14} /> : <TaskTypeIcon type={key} />}</span>
                {key === 'linked' ? 'Linked work' : key === 'all' ? 'All' : TASK_TYPES[key].label}
                {count > 0 && <span className="agt-type-tab__count">{count}</span>}
                {matching.some(item => item.state.label === 'Needs you') && <span className="agt-type-tab__needs" title="Needs you" />}
              </button>;
            })}
          </div>
        </div>
        {selecting && (
          <div className="agt-selbar">
            <span className="agt-selbar__count">{selected.length} selected</span>
            <button type="button" className="agt-selbar__link" onClick={() => setSelected(visibleTasks.map((task) => task.id))}>Select all</button>
            <span className="agt-spacer" />
            <button type="button" className="agt-selbar__btn" onClick={() => archive(selected, active)}>
              {active ? <Archive size={14} aria-hidden="true" /> : <ArchiveRestore size={14} aria-hidden="true" />}
              {active ? 'Archive' : 'Restore'}
            </button>
            <button
              type="button"
              className="agt-selbar__btn is-danger"
              disabled={selectionRunning}
              title={selectionRunning ? 'Selection includes a running task' : 'Delete permanently'}
              onClick={() => requestDelete(selected)}
            >
              <Trash2 size={14} aria-hidden="true" />
              Delete
            </button>
            <button type="button" className="agt-selbar__link is-muted" onClick={() => setSelected([])}>Cancel</button>
          </div>
        )}
        {error !== null && <div className="cmt-error" role="alert">{error}</div>}
        {loading && <div className="agt-loading">Loading agent tasks…</div>}
        {type === 'linked' && <LinkedWorkList links={linkedShelf} error={linked.error} />}
        {type !== 'linked' && !loading && visible.length === 0 && (active ? (
          <div className="agt-items-empty">{type === 'all' ? 'No tasks yet.' : 'No tasks of this type yet.'}</div>
        ) : (
          <div className="agt-items-empty">
            <span>{type === 'all' ? 'No archived tasks.' : 'No archived tasks of this type.'}</span>
            <details className="agt-archive-info">
              <summary>When are tasks archived?</summary>
              <p>Tasks without local changes archive after 7 idle days with no pull request,
                14 idle days with an open pull request, or 1 idle day once all their pull requests have closed or merged.</p>
            </details>
          </div>
        ))}
        <div className={`agt-items${selecting ? ' has-selection' : ''}`}>
          {today.length > 0 && (
            <section className="agt-day is-today" aria-label="Today">
              <div className="agt-day__head">
                <span className="agt-day__label">Today</span>
                <span className="agt-day__date">{todayDate}</span>
              </div>
              <div className="agt-item-grid">
                {today.map((item) => <TaskItemCard key={item.key} item={item} {...handlers(item)} />)}
              </div>
            </section>
          )}
          {groups.map((group) => (
            <section className="agt-day" key={group.key} aria-label={group.label}>
              <div className="agt-day__head">
                <span className="agt-day__label">{group.label}</span>
                <span className="agt-day__date">{group.date}</span>
              </div>
              <div className="agt-item-rows">
                {group.items.map((item) => <TaskItemRow key={item.key} item={item} {...handlers(item)} />)}
              </div>
            </section>
          ))}
        </div>

        {/* Anchored under the list: sending this first message is what creates a task. */}
        {active && (
          <ComposerDock>
            <TaskComposer {...composer} repository={repository} backport={backports} shortcuts />
          </ComposerDock>
        )}
      </div>
      {toast !== null && (
        <Toast
          key={toast.id}
          className={active ? 'is-raised' : ''}
          durationMs={5000}
          text={toast.text}
          onUndo={toast.undo}
          onDismiss={() => setToast(null)}
        />
      )}
      {confirm !== null && <DeleteTasksDialog tasks={confirm} busy={deleting} onConfirm={confirmDelete} onCancel={() => setConfirm(null)} />}
    </div>
  );
}
