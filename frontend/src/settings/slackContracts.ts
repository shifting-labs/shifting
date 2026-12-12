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
import type { SlackAgentDto, SlackCardDto, SlackGroupChange, SlackGroupChannelDto, SlackGroupChannelRule, SlackGroupDay, SlackGroupReach, SlackGroupWorkspaceDto, SlackChannelDto, SlackChannelReadDto, SlackWorkspaceChannelsDto, SlackWorkspacePicturesDto, SlackHandoffDto, SlackReplyInput, SlackSentDto, SlackThreadDto, SlackTicketCreatedDto, SlackTicketDestination, SlackTicketDraftDto, SlackTicketDto,
  SlackViewDto } from '../types';
import { mcpLaneId, mcpServerId } from './mcpContracts';

export function parseSlackView(value: unknown): SlackViewDto {
  const row = object(value, 'Slack');
  return {
    laneId: mcpLaneId(row.laneId),
    laneLabel: text(row.laneLabel, 'account'),
    claude: flag(row.claude, 'Claude account'),
    shown: flag(row.shown, 'Slack shown'),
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
        groups: list(workspace.groups, 'groups').map(group => text(group, 'group')),
        agent: slackAgent(workspace.agent),
        on: flag(workspace.on, 'Slack workspace on'),
        codex: flag(workspace.codex, 'Codex Slack workspace'),
      };
    }),
    checkedAt: optionalText(row.checkedAt, 'checked'),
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

function slackChannel(value: unknown): SlackChannelDto {
  const channel = object(value, 'Slack channel');
  return { id: slackId(channel.id), name: text(channel.name, 'channel name'), secret: flag(channel.secret, 'private channel'), purpose: text(channel.purpose, 'purpose') };
}

export function parseSlackChannels(value: unknown): SlackChannelDto[] {
  return list(value, 'Slack channels').map(slackChannel);
}

export function parseSlackWorkspaceChannels(value: unknown): SlackWorkspaceChannelsDto[] {
  return list(value, 'Slack workspaces').map(entry => {
    const workspace = object(entry, 'Slack workspace');
    return { serverId: mcpServerId(workspace.serverId), channels: parseSlackChannels(workspace.channels) };
  });
}

/** People's Slack pictures by workspace; only https links to Slack's and Gravatar's image hosts are kept. */
export function parseSlackPictures(value: unknown): SlackWorkspacePicturesDto[] {
  return list(value, 'Slack workspaces').map(entry => {
    const workspace = object(entry, 'Slack workspace');
    const pictures = Object.entries(object(workspace.pictures, 'Slack pictures')).flatMap(([userId, link]) => {
      if (!/^[UW][A-Z0-9]+$/.test(userId) || typeof link !== 'string') return [];
      const url = URL.canParse(link) ? new URL(link) : null;
      return url?.protocol === 'https:' && (url.hostname === 'secure.gravatar.com' || url.hostname.endsWith('.slack-edge.com')) ? [[userId, link] as const] : [];
    });
    return { serverId: mcpServerId(workspace.serverId), pictures: Object.fromEntries(pictures) };
  });
}

/** The channels the renderer saves for one workspace, checked before they reach the backend. */
export function slackChannels(value: unknown): SlackChannelDto[] {
  const channels = parseSlackChannels(value);
  if (channels.length > 30) throw new Error('Add at most 30 channels');
  return channels;
}

export function parseSlackChannelRead(value: unknown): SlackChannelReadDto {
  const read = object(value, 'Slack channel');
  return {
    channelId: slackId(read.channelId),
    channelName: text(read.channelName, 'channel name'),
    messages: list(read.messages, 'messages').map(item => {
      const message = object(item, 'message');
      const replies = message.replies;
      if (typeof replies !== 'number' || !Number.isInteger(replies) || replies < 0) throw new Error('Invalid reply count');
      return { ts: slackTs(message.ts), authorId: text(message.authorId, 'author'), authorName: text(message.authorName, 'author name'),
        text: text(message.text, 'message'), replies };
    }),
    earlier: optionalText(read.earlier, 'cursor'),
    readAt: text(read.readAt, 'read'),
  };
}

/** The group handles the renderer sends, checked before they reach the backend, which normalizes them. */
export function slackGroups(value: unknown): string[] {
  const groups = list(value, 'groups').map(group => text(group, 'group'));
  if (groups.length > 20) throw new Error('Add at most 20 groups');
  return groups;
}

/** A Slack channel or user id, as the renderer may name one to the backend. */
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

/** The Slack group's workspaces and their settings, as the backend keeps them. */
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

export function parseSlackThread(value: unknown): SlackThreadDto {
  const thread = object(value, 'Slack thread');
  return {
    channelId: slackId(thread.channelId),
    posts: list(thread.posts, 'messages').map(item => {
      const post = object(item, 'message');
      return { ts: slackTs(post.ts), authorId: text(post.authorId, 'author'), authorName: text(post.authorName, 'author name'), text: text(post.text, 'message') };
    }),
  };
}

/** A reply the renderer sends, checked before it reaches the backend. */
/** A reply the renderer sends; a draft to polish may be empty, which drafts one from the thread. */
export function slackReply(value: unknown, draft = false): SlackReplyInput {
  const reply = object(value, 'Slack reply');
  const words = text(reply.text, 'reply');
  if ((!draft && words.trim() === '') || words.length > 5000) throw new Error('A reply has 1 to 5000 characters');
  return { serverId: reply.serverId == null ? null : mcpServerId(reply.serverId), channelId: slackId(reply.channelId),
    threadTs: reply.threadTs == null ? null : slackTs(reply.threadTs), conversationTs: slackTs(reply.conversationTs), text: words };
}

export function parseSlackSent(value: unknown): SlackSentDto {
  const sent = object(value, 'sent reply');
  return { permalink: text(sent.permalink, 'link'), ts: slackTs(sent.ts) };
}

export function parseSlackPolished(value: unknown): string {
  return text(object(value, 'polished reply').text, 'polished reply');
}
