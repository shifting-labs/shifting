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
import { describe, expect, it } from 'vitest';
import { parsePs } from './sampler';
import { parseFootprints } from './contracts';
import { appOf, busiest, cpuSplit, groupApps, loadVerdict, parseSysctl, parseVmStat, processLabel } from './thisMac';

const GB = 1024 ** 3;

describe('appOf', () => {
  it('names a process by the app bundle or system folder its program lives in', () => {
    expect(appOf('kernel_task', 0)).toEqual({ name: 'macOS', kind: 'macos' });
    expect(appOf('/usr/libexec/routined', 149)).toEqual({ name: 'macOS', kind: 'macos' });
    expect(appOf('/System/Library/CoreServices/CoreServicesUIAgent.app/Contents/MacOS/CoreServicesUIAgent', 147)).toEqual({ name: 'macOS', kind: 'macos' });
    expect(appOf('/private/var/db/com.apple.xpc.roleaccountd.staging/exec/1.xpc/Contents/MacOS/dtarbiter', 9)).toEqual({ name: 'macOS', kind: 'macos' });
    expect(appOf('/System/Applications/Utilities/Terminal.app/Contents/MacOS/Terminal', 9)).toEqual({ name: 'Terminal', kind: 'app' });
    expect(appOf('/Applications/Google Chrome.app/Contents/Frameworks/Google Chrome Framework.framework/Helpers/Google Chrome Helper.app/Contents/MacOS/Google Chrome Helper', 9))
      .toEqual({ name: 'Google Chrome', kind: 'app' });
    expect(appOf('/Users/someone/Library/Application Support/JetBrains/Daemon/jetbrainsd.app/Contents/MacOS/jetbrainsd', 9)).toEqual({ name: 'jetbrainsd', kind: 'app' });
    expect(appOf('/Applications/Xcode.app/Contents/Developer/Applications/Simulator.app/Contents/MacOS/Simulator', 9)).toEqual({ name: 'Simulator', kind: 'app' });
    expect(appOf('launchd_sim', 9)).toEqual({ name: 'Simulator', kind: 'app' });
    expect(appOf('/Library/Developer/PrivateFrameworks/CoreSimulator.framework/Versions/A/XPCServices/com.apple.CoreSimulator.CoreSimulatorService.xpc/Contents/MacOS/'
      + 'com.apple.CoreSimulator.CoreSimulatorService', 9)).toEqual({ name: 'Simulator', kind: 'app' });
    expect(appOf('/bin/zsh', 9)).toEqual({ name: 'zsh', kind: 'program' });
    expect(appOf('-zsh', 9)).toEqual({ name: 'zsh', kind: 'program' });
    expect(appOf('/Library/Java/JavaVirtualMachines/jdk-25.jdk/Contents/Home/bin/java', 9)).toEqual({ name: 'java', kind: 'program' });
  });
});

describe('groupApps', () => {
  const rows = parsePs([
    '    0     0  12.0  4000 kernel_task',
    '    1     0   0.0  2000 /sbin/launchd',
    '  100     1   8.0 400000 /Applications/Claude.app/Contents/MacOS/Claude',
    '  101   100   4.0 200000 /Applications/Claude.app/Contents/Frameworks/Claude Helper (Renderer).app/Contents/MacOS/Claude Helper (Renderer)',
    '  102   100   1.0 100000 /Applications/Claude.app/Contents/Frameworks/Claude Helper (GPU).app/Contents/MacOS/Claude Helper (GPU)',
    '  103   100   0.0  50000 /bin/zsh',
    '  104   103  32.0 900000 /usr/bin/java',
    '  200     1   0.0  80000 /System/Applications/Utilities/Terminal.app/Contents/MacOS/Terminal',
    '  201   200   0.0   3000 login',
    '  202   201   0.0   4000 -zsh',
    '  203   202  16.0 300000 /Users/someone/app/node_modules/electron/dist/Electron.app/Contents/MacOS/Electron',
    '  204   203   2.0 150000 /Users/someone/app/node_modules/electron/dist/Electron.app/Contents/Frameworks/Electron Helper.app/Contents/MacOS/Electron Helper',
    '  300     1   0.0   6000 /bin/zsh',
    '  301     1   0.0   6000 /bin/zsh',
  ].join('\n'));
  // Footprints for two processes; the rest fall back to resident size, as other users' daemons do.
  const footprints = new Map([[101, 500000 * 1024], [104, 300000 * 1024]]);
  const { apps, appOf: names } = groupApps(rows, new Set([203, 204]), 16, footprints);
  const byName = new Map(apps.map(app => [app.name, app]));

  it('counts each process under the app that launchd started its tree from', () => {
    expect(byName.get('Claude')).toMatchObject({ kind: 'app', processes: 5, cpu: 45 / 16 });
    expect(byName.get('Claude')?.memoryBytes).toBe((400000 + 500000 + 100000 + 50000 + 300000) * 1024);
    expect(byName.get('macOS')).toMatchObject({ kind: 'macos', processes: 2, cpu: 12 / 16 });
    expect(byName.get('Terminal')).toMatchObject({ processes: 3 });
    expect(names.get(104)).toBe('Claude');
  });

  it('counts Shifting by its own processes, wherever they hang', () => {
    expect(byName.get('Shifting')).toMatchObject({ kind: 'shifting', processes: 2, cpu: 18 / 16 });
    expect(byName.has('Electron')).toBe(false);
  });

  it('shows shells left behind by quit apps by their own name, and names programs by memory with counts', () => {
    expect(byName.get('zsh')).toMatchObject({ kind: 'program', processes: 2, sub: 'zsh ×2' });
    expect(byName.get('Claude')?.sub).toBe('Claude Helper ×2 · Claude · java · zsh');
  });

  it('picks an app\'s busiest processes by the sorted column', () => {
    expect(busiest(rows, names, footprints, 'Claude', 'cpu', 2).map(row => row.pid)).toEqual([104, 100]);
    expect(busiest(rows, names, footprints, 'Claude', 'memory', 2).map(row => row.pid)).toEqual([101, 100]);
    expect(busiest(rows, names, footprints, 'Claude', 'cpu').length).toBe(5);
  });
});

describe('processLabel', () => {
  it('names java commands by what they run and app processes by their program', () => {
    expect(processLabel('/usr/bin/java', '/usr/bin/java -classpath /opt/maven/boot/plexus-classworlds.jar -Dmaven.home=/opt/maven -Xmx2g '
      + 'org.codehaus.plexus.classworlds.launcher.Launcher -T 2 -pl :app-review verify')).toBe('java · mvn -T 2 -pl :app-review verify');
    expect(processLabel('/usr/bin/java', '/usr/bin/java -Xmx1g -jar /repo/target/surefire/surefirebooter-1.jar /repo/target/surefire'))
      .toBe('java · surefirebooter-1.jar /repo/target/surefire');
    expect(processLabel('/usr/bin/java', '/usr/bin/java --add-opens java.base/java.lang=ALL-UNNAMED -cp a.jar org.gradle.launcher.daemon.bootstrap.GradleDaemon 8.10'))
      .toBe('java · GradleDaemon 8.10');
    expect(processLabel('/bin/zsh', "/bin/zsh -c source /tmp/snapshot.sh && eval 'npm test'")).toBe('npm test');
    expect(processLabel('/Applications/Claude.app/Contents/MacOS/Claude', '/Applications/Claude.app/Contents/MacOS/Claude --type=renderer')).toBe('Claude');
    expect(processLabel('/usr/bin/java', undefined)).toBe('java');
  });
});

describe('system reads', () => {
  it('reads footprints by process id and drops anything else', () => {
    expect([...parseFootprints({ 12: 4096, '13': 8192, x: 1, 14: -1, 15: 'big' })]).toEqual([[12, 4096], [13, 8192]]);
    expect(parseFootprints(null).size).toBe(0);
  });

  it('reads memory from vm_stat: apps, wired, compressed, cached and free', () => {
    const memory = parseVmStat([
      'Mach Virtual Memory Statistics: (page size of 16384 bytes)',
      'Pages free:                                   213915.',
      'Pages active:                                3668388.',
      'Pages wired down:                             685122.',
      'Pages purgeable:                              120689.',
      'File-backed pages:                           1335462.',
      'Anonymous pages:                             5999032.',
      'Pages occupied by compressor:                  96365.',
    ].join('\n'), 128 * GB);
    const page = 16384;
    expect(memory).toEqual({
      totalBytes: 128 * GB, appBytes: (5999032 - 120689) * page, wiredBytes: 685122 * page, compressedBytes: 96365 * page,
      cachedBytes: (1335462 + 120689) * page, freeBytes: 213915 * page, availableBytes: (213915 + 1335462 + 120689) * page,
    });
    expect(parseVmStat('', 1)).toBeNull();
  });

  it('reads memory pressure and swap from sysctl', () => {
    expect(parseSysctl('kern.memorystatus_vm_pressure_level: 1\nvm.swapusage: total = 5120.00M  used = 3601.75M  free = 1518.25M  (encrypted)'))
      .toEqual({ pressure: 'normal', swapUsedBytes: 3601.75 * 1024 ** 2 });
    expect(parseSysctl('kern.memorystatus_vm_pressure_level: 4\nvm.swapusage: total = 0.00M  used = 0.00M  free = 0.00M').pressure).toBe('critical');
    expect(parseSysctl('')).toEqual({ pressure: null, swapUsedBytes: 0 });
  });

  it('splits CPU time between two reads into apps, the kernel and idle', () => {
    const times = (user: number, sys: number, idle: number) => ({ user, nice: 0, sys, idle, irq: 0 });
    expect(cpuSplit([times(0, 0, 0), times(0, 0, 0)], [times(30, 10, 60), times(50, 10, 40)])).toEqual({ apps: 40, system: 10, idle: 50 });
    expect(cpuSplit([times(5, 5, 5)], [times(5, 5, 5)])).toBeNull();
  });

  it('judges load per core, and calls a Mac with half its cores idle now busy at most', () => {
    expect(loadVerdict(8, 16, 90).label).toBe('Calm');
    expect(loadVerdict(16, 16, 10).label).toBe('Busy');
    expect(loadVerdict(850, 16, 5)).toEqual({ tone: 'bad', label: 'Overloaded' });
    expect(loadVerdict(850, 16, null).label).toBe('Overloaded');
    expect(loadVerdict(40, 16, 68)).toEqual({ tone: 'warn', label: 'Busy' });
    expect(loadVerdict(40, 16, 49).label).toBe('Overloaded');
  });
});
