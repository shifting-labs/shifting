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

/**
 * The installed app takes no launch options: macOS opens it with none, and links arrive as open-url. Some options, such as
 * --remote-debugging-port, --ignore-certificate-errors or --disable-web-security, let another program on the Mac read every
 * signed-in page, and the app's fuses cover only Node's own. Electron opens what they ask for only after the main script has
 * run, so quitting while it runs is in time.
 */
export function refuseLaunchOptions(argv: readonly string[], show: (title: string, message: string) => void): void {
  const options = argv.slice(1).filter(argument => argument.startsWith('-'));
  if (!options.length) return;
  show('Shifting was opened with launch options', `Shifting doesn't take launch options (${options.join(' ')}), because some let `
    + 'another program read your signed-in pages. Open Shifting from the Dock or the Applications folder.');
  // app.exit would let the rest of the main script run first.
  process.exit(1);
}
