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
import { useEffect, useState } from 'react';
import type { DevelopmentAutomationDto } from '../types';
import { AutomationControl } from './AutomationControl';

/** The automation new tasks start with, changed here as in Settings → Workflow, which keeps it. Draws nothing until it is read. */
export default function DefaultAutomation() {
  const [value, setValue] = useState<DevelopmentAutomationDto | null>(null);
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    let live = true;
    void window.bridge.getDevelopmentAutomation().then(next => { if (live) setValue(next); }, () => {});
    return () => { live = false; };
  }, []);
  if (value === null) return null;
  return <AutomationControl value={value} disabled={saving} onChange={next => {
    setValue(next);
    setSaving(true);
    void window.bridge.saveDevelopmentAutomation(next).then(setValue, () => setValue(value)).finally(() => setSaving(false));
  }} />;
}
