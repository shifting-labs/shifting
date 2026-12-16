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
import { Search } from 'lucide-react';
import type { KeyboardEvent, Ref } from 'react';
import '../css/pulls.css';

/** The pull request list's search box, reused wherever pull requests are searched by title, #number or @author. */
export default function PullSearchBar({ value, onChange, compact = false, placeholder, label, inputRef, autoFocus, disabled, onKeyDown, className }: {
  value: string;
  onChange: (value: string) => void;
  /** A narrow list shortens the placeholder. */
  compact?: boolean;
  placeholder?: string;
  label?: string;
  inputRef?: Ref<HTMLInputElement>;
  autoFocus?: boolean;
  disabled?: boolean;
  onKeyDown?: (event: KeyboardEvent<HTMLInputElement>) => void;
  className?: string;
}) {
  return <div className={`pulls-search${className === undefined ? '' : ` ${className}`}`}>
    {placeholder === undefined && <Search size={16} aria-hidden="true" />}
    <input
      ref={inputRef}
      type="search"
      value={value}
      autoFocus={autoFocus}
      disabled={disabled}
      placeholder={placeholder ?? (compact ? 'Search pull requests' : 'Search by title, #number, or @author')}
      aria-label={label ?? 'Search pull requests by title, number, or author'}
      onChange={event => onChange(event.target.value)}
      onKeyDown={onKeyDown}
    />
  </div>;
}
