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
import { flag, list, object, oneOf, optionalText, text } from '../pulls/wireParse';
import type { SlackAgentDto, SlackCardDto, SlackGroupChange, SlackGroupChannelDto, SlackGroupChannelRule, SlackGroupDay, SlackGroupReach, SlackGroupWorkspaceDto,
  SlackHandoffDto, SlackReplyInput, SlackSendInput, SlackTicketCreatedDto, SlackTicketDestination, SlackTicketDraftDto, SlackTicketDto, SlackViewDto } from '../types';
import { mcpLaneId, mcpServerId } from './mcpContracts';

export function parseSlackView(value: unknown): SlackViewDto {
  const row = object(value, 'Slack');
  return {
    laneId: mcpLaneId(row.laneId),
    laneLabel: text(row.laneLabel, 'account'),
    claude: flag(row.claude, 'Claude account'),
    workspaces: list(row.workspaces, 'Slack workspaces').map(entry => {
      const workspace = object(entry, 'Slack workspace');
      const profile = workspace.profile == null ? null : object(workspace.profile, 'Slack profile');
      return {
        serverId: mcpServerId(workspace.serverId),
        profile: profile === null ? null : {
          userId: text(profile.userId, 'Slack user'),
          name: text(profile.name, 'Slack name'),
          workspace: optionalText(profile.workspace, 'Slack workspace') ?? '',
        },
        agent: slackAgent(workspace.agent),
        codex: flag(workspace.codex, 'Codex Slack workspace'),
      };
    }),
  };
}

function slackAgent(value: unknown): SlackAgentDto {
  const agent = object(value, 'Slack agent');
  return {
    laneId: mcpLaneId(agent.laneId),
    label: text(agent.label, 'account'),
    model: text(agent.model, 'model'),
    modelLabel: text(agent.modelLabel, 'model'),
    explicit: flag(agent.explicit, 'chosen agent'),
    claude: flag(agent.claude, 'Claude account'),
  };
}

/** The agent the renderer chooses for a Slack workspace, or null for the Messages model. */
export function slackAgentChoice(value: unknown): { configId: string; model: string } | null {
  if (value === null) return null;
  const choice = object(value, 'Slack agent');
  return { configId: mcpLaneId(choice.configId), model: text(choice.model, 'model') };
}

const REACHES = ['EVERY_MESSAGE', 'MENTIONS', 'CATCH_UP', 'OFF'] as const;
const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'] as const;
const EVERY = [0, 2, 15, 60];

function channelRule(value: unknown): SlackGroupChannelRule {
  const rule = object(value, 'channel rule');
  const days = list(rule.days, 'days').map(day => oneOf(day, DAYS, 'day') as SlackGroupDay);
  const reach = oneOf(rule.reach, REACHES, 'reach') as SlackGroupReach;
  if (reach === 'CATCH_UP' && days.length === 0) throw new Error('Pick the days to catch up');
  return { reach, days };
}

function channelRules(value: unknown): Record<string, SlackGroupChannelRule> {
  return Object.fromEntries(Object.entries(object(value, 'channel rules')).map(([channel, rule]) => [slackId(channel), channelRule(rule)]));
}

function every(value: unknown): number {
  if (typeof value !== 'number' || !EVERY.includes(value)) throw new Error('Check every 2, 15 or 60 minutes, or never');
  return value;
}

/** The Slack pages' workspaces and their settings, as the backend keeps them. */
export function parseSlackGroupSettings(value: unknown): SlackGroupWorkspaceDto[] {
  return list(value, 'Slack group workspaces').map(entry => {
    const view = object(entry, 'Slack group workspace');
    const workspace = object(view.workspace, 'workspace');
    const settings = object(view.settings, 'settings');
    return {
      team: slackId(workspace.team), name: text(workspace.name, 'workspace name'), url: text(workspace.url, 'workspace address'), userId: slackId(workspace.userId),
      live: flag(workspace.live, 'live'),
      mentions: list(workspace.mentions, 'team mentions').map(item => {
        const mention = object(item, 'team mention');
        return { id: slackId(mention.id), handle: text(mention.handle, 'handle') };
      }),
      everyMinutes: every(settings.everyMinutes), dms: oneOf(settings.dms, REACHES, 'DMs') as SlackGroupReach, mpims: oneOf(settings.mpims, REACHES, 'multi-person DMs') as SlackGroupReach,
      channels: channelRules(settings.channels), checkedAt: optionalText(view.checkedAt, 'checked'),
    };
  });
}

/** A change the renderer asks for, checked before it reaches the backend. */
export function slackGroupChange(value: unknown): SlackGroupChange {
  const change = object(value, 'Slack group change');
  return {
    ...(change.everyMinutes === undefined ? {} : { everyMinutes: every(change.everyMinutes) }),
    ...(change.dms === undefined ? {} : { dms: oneOf(change.dms, REACHES, 'DMs') as SlackGroupReach }),
    ...(change.mpims === undefined ? {} : { mpims: oneOf(change.mpims, REACHES, 'multi-person DMs') as SlackGroupReach }),
    ...(change.channels === undefined ? {} : { channels: channelRules(change.channels) }),
  };
}

export function parseSlackGroupChannels(value: unknown): SlackGroupChannelDto[] {
  return list(value, 'channels').map(entry => {
    const channel = object(entry, 'channel');
    return { id: slackId(channel.id), name: text(channel.name, 'channel name'), private: flag(channel.private, 'private') };
  });
}

export function slackId(value: unknown): string {
  if (typeof value !== 'string' || !/^[A-Z0-9]{1,32}$/.test(value)) throw new Error('Invalid Slack id');
  return value;
}

/** A Slack message timestamp, its id within a channel. */
export function slackTs(value: unknown): string {
  if (typeof value !== 'string' || !/^\d{1,16}\.\d{1,8}$/.test(value)) throw new Error('Invalid Slack message');
  return value;
}

export function parseSlackCards(value: unknown): SlackCardDto[] {
  return list(value, 'Slack cards').map(entry => {
    const card = object(entry, 'Slack card');
    return {
      key: text(card.key, 'card key'),
      serverId: mcpServerId(card.serverId),
      channelId: slackId(card.channelId),
      channelName: text(card.channelName, 'channel'),
      threadTs: slackTs(card.threadTs),
      kind: oneOf(card.kind, ['MENTION', 'GROUP', 'DM', 'THREAD', 'CHANNEL', 'CATCHUP'] as const, 'card kind'),
      yours: flag(card.yours, 'started the thread'),
      group: optionalText(card.group, 'group'),
      posts: list(card.posts, 'messages').map(item => {
        const post = object(item, 'message');
        return {
          ts: slackTs(post.ts), authorId: text(post.authorId, 'author'), authorName: text(post.authorName, 'author name'), text: text(post.text, 'message'),
          permalink: text(post.permalink, 'link'), sentAt: text(post.sentAt, 'sent'), blocks: optionalText(post.blocks, 'structure'),
        };
      }),
      handoff: card.handoff == null ? null : slackHandoff(card.handoff),
    };
  });
}

function slackHandoff(value: unknown): SlackHandoffDto {
  const handoff = object(value, 'hand-off');
  return {
    taskId: text(handoff.taskId, 'task'), workspaceId: optionalText(handoff.workspaceId, 'workspace'), title: text(handoff.title, 'task title'),
    agent: text(handoff.agent, 'agent'), turnId: optionalText(handoff.turnId, 'turn'), model: optionalText(handoff.model, 'model'), repository: text(handoff.repository, 'repository'),
    branch: optionalText(handoff.branch, 'branch'),
    status: oneOf(handoff.status, ['STARTING', 'RUNNING', 'NEEDS_YOU', 'ANSWERED', 'STOPPED', 'FAILED'] as const, 'hand-off status'),
    steps: list(handoff.steps, 'steps').map(item => {
      const step = object(item, 'step');
      return { text: text(step.text, 'step'), state: oneOf(step.state, ['PENDING', 'IN_PROGRESS', 'COMPLETED'] as const, 'step state') };
    }),
    approvalId: optionalText(handoff.approvalId, 'approval'), answer: optionalText(handoff.answer, 'answer'), reason: optionalText(handoff.reason, 'reason'),
    questions: list(handoff.questions, 'questions').map(question => text(question, 'question')), plan: text(handoff.plan, 'plan'),
    letThemKnow: optionalText(handoff.letThemKnow, 'suggested reply'), at: text(handoff.at, 'handed off'), endedAt: optionalText(handoff.endedAt, 'ended'),
    replied: flag(handoff.replied, 'replied'), ticket: handoff.ticket == null ? null : slackTicket(handoff.ticket),
  };
}

function slackTicket(value: unknown): SlackTicketDto {
  const ticket = object(value, 'ticket');
  return { connectionId: text(ticket.connectionId, 'Jira connection'), cloudId: text(ticket.cloudId, 'Jira site'), issueId: text(ticket.issueId, 'ticket'),
    key: text(ticket.key, 'ticket key'), title: text(ticket.title, 'ticket title') };
}

function destination(value: unknown): SlackTicketDestination {
  const to = object(value, 'Jira project');
  return { connectionId: text(to.connectionId, 'Jira connection'), cloudId: text(to.cloudId, 'Jira site'), project: text(to.project, 'project'),
    typeId: text(to.typeId, 'work type') };
}

export function parseSlackTicketDraft(value: unknown): SlackTicketDraftDto {
  const draft = object(value, 'ticket draft');
  return { title: text(draft.title, 'title'), description: text(draft.description, 'description'),
    labels: list(draft.labels, 'labels').map(label => text(label, 'label')), last: draft.last == null ? null : destination(draft.last) };
}

export function parseSlackTicketCreated(value: unknown): SlackTicketCreatedDto {
  const created = object(value, 'created ticket');
  return { ticket: slackTicket(created.ticket), url: text(created.url, 'ticket link'), warning: optionalText(created.warning, 'warning') };
}

/** The ticket the user approved, checked before it reaches the backend. */
export function slackTicketRequest(value: unknown): { destination: SlackTicketDestination; title: string; description: string; labels: string[] } {
  const ticket = object(value, 'ticket');
  return { destination: destination(ticket.destination), title: text(ticket.title, 'title'), description: text(ticket.description, 'description'),
    labels: list(ticket.labels, 'labels').map(label => text(label, 'label')) };
}

/** A Slack card's key, as the renderer names a card to draft a reply for. */
export function slackCard(value: unknown): string {
  const card = text(value, 'card');
  if (!/^slack:[A-Z0-9]{1,32}:(\d{1,16}\.\d{1,8}|catchup)$/.test(card)) throw new Error('That is not a Slack card');
  return card;
}

/** A reply to polish, checked before it reaches the backend; an empty draft drafts one from the thread. */
export function slackReply(value: unknown): SlackReplyInput {
  const reply = object(value, 'Slack reply');
  const words = text(reply.text, 'reply');
  if (words.length > 5000) throw new Error('A reply has at most 5000 characters');
  return { serverId: reply.serverId == null ? null : slackTeam(reply.serverId), channelId: slackId(reply.channelId),
    threadTs: reply.threadTs == null ? null : slackTs(reply.threadTs), conversationTs: slackTs(reply.conversationTs), text: words };
}

/** People a window shows without a picture, as Slack group workspace and user ids; anything else in the list is left out. */
export function slackFaces(value: unknown): { serverId: string; userId: string }[] {
  if (!Array.isArray(value)) return [];
  // ponytail: a window shows a few dozen faces at most; more wait for its next ask.
  return value.slice(0, 50).filter((face): face is { serverId: string; userId: string } => typeof face === 'object' && face !== null
    && /^[TE][A-Z0-9]{1,31}$/.test(String((face as { serverId?: unknown }).serverId))
    && /^[UW][A-Z0-9]{1,31}$/.test(String((face as { userId?: unknown }).userId)))
    .map(face => ({ serverId: face.serverId, userId: face.userId }));
}

/** A Slack group's workspace, named by its team id. */
export function slackTeam(value: unknown): string {
  const team = text(value, 'Slack workspace');
  if (!/^[TE][A-Z0-9]{1,31}$/.test(team)) throw new Error('That is not a Slack group workspace');
  return team;
}

/** Words to post through a Slack group's page, checked before they reach it. */
export function slackSend(value: unknown): SlackSendInput {
  const send = object(value, 'Slack message');
  const words = text(send.text, 'message');
  if (words.trim() === '' || words.length > 5000) throw new Error('A message has 1 to 5000 characters');
  return { team: slackTeam(send.team), channelId: slackId(send.channelId), threadTs: send.threadTs == null ? null : slackTs(send.threadTs), text: words };
}

export function parseSlackPolished(value: unknown): string {
  return text(object(value, 'polished reply').text, 'polished reply');
}
