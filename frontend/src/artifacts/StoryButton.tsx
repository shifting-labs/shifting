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
import { BookOpen } from 'lucide-react';
import type { StoryLinkDto } from '../types';
import { openArtifact } from './ArtifactsPage';

/** The story a finished item belongs to, by the item's subject such as "owner/repo#12", whatever its case. */
export function storyOf(stories: Record<string, StoryLinkDto>, subject: string): StoryLinkDto | undefined {
  return stories[subject.toLowerCase()];
}

/** Opens a finished item's story page in its repository's Artifacts; a bare icon where a row has no room for the word. */
export function StoryButton({ story, iconOnly = false, className = 'assistant-text-button' }: { story: StoryLinkDto; iconOnly?: boolean; className?: string }) {
  return (
    <button type="button" className={`${className} story-button`} title="Read the story of this work" aria-label={iconOnly ? 'Read the story of this work' : undefined}
      onClick={event => {
        event.stopPropagation();
        openArtifact(story.workspaceId, story.artifactId);
      }}>
      <BookOpen size={14} aria-hidden="true" />{!iconOnly && 'Story'}
    </button>
  );
}
