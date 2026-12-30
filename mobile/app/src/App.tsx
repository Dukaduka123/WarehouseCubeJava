import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Clipboard from 'expo-clipboard';
import { StatusBar } from 'expo-status-bar';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  AppState,
  BackHandler,
  Keyboard,
  KeyboardAvoidingView,
  Linking,
  PermissionsAndroid,
  Platform,
  Pressable,
  ScrollView,
  StyleProp,
  StyleSheet,
  Text,
  TextInput,
  View,
  ViewStyle,
} from 'react-native';
import { SafeAreaProvider, useSafeAreaInsets } from 'react-native-safe-area-context';

import { Failure, Measured, resetScan, ScanBoxView, ScanMode, setCorner, Shown } from '../modules/scan-box';
import * as Desk from './desk';
import { colors, fonts } from './theme';
import { cubicFeet, cubicMeters, format, formatVolume, fromMeters, LengthUnit, number, toMeters, unitOf, UNITS } from './units';

/** What a confirmed size is for. */
type Target = {
  kind: 'none' | 'request' | 'new' | 'pallet';
  id: string;
  title: string;
  /** Set by a link from the page for phones: the computer's state does not change it. */
  fixed: boolean;
};

/** A notice in the middle: no camera, the phone cannot measure, paused, the computer. */
type Notice = {
  kind: string;
  title: string;
  body: string;
  first: string;
  onFirst: () => void;
  second?: string;
  onSecond?: () => void;
};

type Note = { text: string; ok: boolean };

const NO_TARGET: Target = { kind: 'none', id: '', title: '', fixed: false };
const NEW_LINE: Target = { kind: 'new', id: '', title: '', fixed: false };
const IDLE_MILLIS = 180000;
const MANUAL_STEPS = [
  'Aim the mark at a corner of the box where it meets the floor, then Set corner',
  'Now the next corner along the base',
  'Now the third corner of the base',
  'Now a top corner, straight above one of them',
];
/** The notices the camera itself gives: they go when the camera gives a picture again. */
const CAMERA_NOTICES = ['camera', 'unsupported', 'install', 'stopped'];

export default function App() {
  return (
    <SafeAreaProvider>
      <StatusBar hidden />
      <Screen />
    </SafeAreaProvider>
  );
}

/**
 * The one screen of the app: the camera with the box drawn on it, the size for confirmation, and
 * the link to the WarehouseCube computer the size is sent to. The same on both phones.
 */
function Screen() {
  const insets = useSafeAreaInsets();
  const [running, setRunning] = useState(false);
  const [mode, setMode] = useState<ScanMode>('scan');
  const [seen, setSeen] = useState<Shown | null>(null);
  const [torch, setTorch] = useState(false);
  const [unit, setUnit] = useState<LengthUnit>(unitOf('in'));
  const unitChosen = useRef(false);
  const [desk, setDesk] = useState<Desk.DeskAddress | null>(null);
  const [reached, setReached] = useState(true);
  const [project, setProject] = useState<string | null>(null);
  const [target, setTarget] = useState<Target>(NO_TARGET);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const [pairNote, setPairNote] = useState('');
  const [pollKick, setPollKick] = useState(0);

  // ---- the sheet with the measured size
  const [measured, setMeasured] = useState<Measured | null>(null);
  const [adjusting, setAdjusting] = useState(false);
  const [sending, setSending] = useState(false);
  const [sent, setSent] = useState(false);
  const [palletChecked, setPalletChecked] = useState(false);
  const [note, setNote] = useState<Note | null>(null);
  const [name, setName] = useState('');
  const [code, setCode] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [sizes, setSizes] = useState<string[]>(['', '', '']);

  // what the things that happen later (a frame, an answer, a timer) need to know as it is then
  const live = useRef({ desk, target, sheet: false, sending, notice, mode, running });
  live.current = { desk, target, sheet: measured != null, sending, notice, mode, running };
  const lastActive = useRef(Date.now());
  const cameraAsked = useRef(false);
  const idle = useRef(false);
  const sendToken = useRef(0);
  const toastToken = useRef(0);

  const say = useCallback((words: string) => {
    const token = ++toastToken.current;
    setToast(words);
    setTimeout(() => {
      if (token === toastToken.current) {
        setToast(null);
      }
    }, 3500);
  }, []);

  // ------------------------------------------------------------------ the camera

  const noCamera = useCallback(() => {
    setNotice({
      kind: 'camera',
      title: 'The camera is needed to measure',
      body:
        'The app measures a box by looking at it with the camera. The picture stays on this phone: ' +
        'nothing of it is stored or sent. Without the camera there is nothing the app can do.',
      first: "Open the app's settings",
      onFirst: () => {
        Linking.openSettings().catch(() => {});
      },
    });
  }, []);

  /** Switch the camera on, when it may be: called at the start and whenever the app comes to the front. */
  const start = useCallback(async () => {
    if (idle.current) {
      return;
    }
    if (Platform.OS === 'android') {
      const camera = PermissionsAndroid.PERMISSIONS.CAMERA;
      let ok = await PermissionsAndroid.check(camera);
      if (!ok && !cameraAsked.current) {
        cameraAsked.current = true;
        ok = (await PermissionsAndroid.request(camera)) === PermissionsAndroid.RESULTS.GRANTED;
      }
      if (!ok) {
        noCamera();
        return;
      }
      setNotice((n) => (n != null && n.kind === 'camera' ? null : n));
    }
    lastActive.current = Date.now();
    setRunning(true);
  }, [noCamera]);

  const again = useCallback(() => {
    setNotice(null);
    setRunning(false);
    setTimeout(() => setRunning(true), 150);
  }, []);

  const onFailure = useCallback(
    (event: { nativeEvent: Failure }) => {
      const f = event.nativeEvent;
      if (f.kind === 'trouble') {
        say(f.message);
      } else if (f.kind === 'camera') {
        noCamera();
      } else if (f.kind === 'unsupported') {
        setNotice({ kind: f.kind, title: f.title, body: f.message, first: 'Close', onFirst: () => setNotice(null) });
      } else {
        setNotice({ kind: f.kind, title: f.title, body: f.message, first: f.kind === 'install' ? 'Install it' : 'Try again', onFirst: again });
      }
    },
    [again, noCamera, say],
  );

  // ------------------------------------------------------------------ the computer

  const connect = useCallback((a: Desk.DeskAddress) => {
    setDesk(a);
    setProject(null);
    setReached(true);
    AsyncStorage.setItem('desk', Desk.base(a)).catch(() => {});
  }, []);

  const closeResult = useCallback(() => {
    sendToken.current++;
    setMeasured(null);
    setSending(false);
    Keyboard.dismiss();
  }, []);

  /** warehousecube://scan?u=<address of the computer>&t=<request|new|pallet>&id=<what for> */
  const link = useCallback(
    (url: string | null | undefined) => {
      const m = /^warehousecube:\/\/scan\/?\?(.*)$/.exec(url ?? '');
      if (m == null) {
        return;
      }
      const values: Record<string, string> = {};
      try {
        for (const pair of m[1].split('&')) {
          const at = pair.indexOf('=');
          const key = decodeURIComponent(at < 0 ? pair : pair.slice(0, at));
          values[key] = at < 0 ? '' : decodeURIComponent(pair.slice(at + 1).replace(/\+/g, ' '));
        }
      } catch {
        return;
      }
      const address = Desk.parseAddress(values.u);
      if (address == null) {
        say('The link names no WarehouseCube computer on this network.');
        return;
      }
      connect(address);
      const what = values.t ?? '';
      const id = values.id ?? '';
      if (what === 'pallet' && id !== '') {
        setTarget({ kind: 'pallet', id, title: id, fixed: true });
      } else if (what === 'request' && id !== '') {
        setTarget({ kind: 'request', id, title: '', fixed: false });
      } else {
        setTarget(NEW_LINE);
      }
      closeResult();
      resetScan();
      setMode('scan');
      setPollKick((k) => k + 1);
    },
    [closeResult, connect, say],
  );

  // at the start: what was kept, a link the app was opened with, the camera
  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const [savedUnit, savedDesk] = await Promise.all([AsyncStorage.getItem('unit'), AsyncStorage.getItem('desk')]);
        if (!alive) {
          return;
        }
        if (savedUnit != null) {
          setUnit(unitOf(savedUnit));
          unitChosen.current = true;
        }
        const kept = Desk.parseAddress(savedDesk);
        if (kept != null) {
          setDesk(kept);
          setTarget(NEW_LINE);
        }
      } catch {
        // nothing was kept
      }
      const first = await Linking.getInitialURL().catch(() => null);
      if (alive) {
        link(first);
        start();
      }
    })();
    const links = Linking.addEventListener('url', (e) => link(e.url));
    const states = AppState.addEventListener('change', (s) => {
      if (s === 'active') {
        start();
        setPollKick((k) => k + 1);
      }
    });
    return () => {
      alive = false;
      links.remove();
      states.remove();
    };
    // once: the functions used here do not change
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // ask the computer every three seconds what it waits for
  useEffect(() => {
    if (desk == null) {
      return;
    }
    let alive = true;
    const tick = async () => {
      if (!alive || AppState.currentState !== 'active' || live.current.sending) {
        return;
      }
      const st = await Desk.state(desk);
      if (!alive) {
        return;
      }
      setReached(st.ok);
      if (!st.ok) {
        return;
      }
      setProject(st.project);
      if (!unitChosen.current && st.lengthUnit != null) {
        setUnit(unitOf(st.lengthUnit));
      }
      const now = live.current;
      if (!now.target.fixed && !now.sheet) {
        const scan = st.scan;
        setTarget((t) => {
          if (scan != null) {
            return t.kind === 'request' && t.id === scan.id && t.title === scan.title ? t : { kind: 'request', id: scan.id, title: scan.title, fixed: false };
          }
          return t.kind === 'new' ? t : NEW_LINE;
        });
      }
    };
    tick();
    const timer = setInterval(tick, 3000);
    return () => {
      alive = false;
      clearInterval(timer);
    };
  }, [desk, pollKick]);

  const computer = useCallback(() => {
    if (desk == null) {
      setPairNote('');
      setMode('pair');
      return;
    }
    const projectName = project ?? '';
    setNotice({
      kind: 'computer',
      title: 'Computer',
      body:
        'Connected to WarehouseCube at ' + Desk.shown(desk) + (projectName === '' ? '' : ', project ' + projectName) + '. A size you confirm is sent there.',
      first: 'Read another code',
      onFirst: () => {
        setNotice(null);
        setPairNote('');
        setMode('pair');
      },
      second: 'Disconnect',
      onSecond: () => {
        setDesk(null);
        setProject(null);
        setTarget(NO_TARGET);
        AsyncStorage.removeItem('desk').catch(() => {});
        setNotice(null);
      },
    });
  }, [desk, project]);

  // ------------------------------------------------------------------ what the camera sees

  const onShown = useCallback(
    (event: { nativeEvent: Shown }) => {
      const s = event.nativeEvent;
      const now = live.current;
      if (now.notice != null && CAMERA_NOTICES.includes(now.notice.kind)) {
        setNotice(null);                                 // the camera gives a picture again
      }
      if (s.box || now.sheet || now.notice != null) {
        lastActive.current = Date.now();
      } else if (Date.now() - lastActive.current > IDLE_MILLIS && now.running) {
        idle.current = true;
        setRunning(false);
        setTorch(false);
        setNotice({
          kind: 'paused',
          title: 'Paused',
          body: 'The camera was switched off to spare the battery: no box was in view for three minutes.',
          first: 'Continue',
          onFirst: () => {
            idle.current = false;
            lastActive.current = Date.now();
            setNotice(null);
            setRunning(true);
          },
        });
        return;
      }
      if (now.mode === 'pair' && s.code != null) {
        const address = Desk.parseAddress(s.code);
        if (address != null) {
          connect(address);
          setTarget(NEW_LINE);
          setMode('scan');
          say('Connected to ' + Desk.shown(address));
        } else {
          setPairNote('That code is not an address of WarehouseCube');
        }
      }
      if (!now.sheet) {
        setSeen(s);                                      // the size on the sheet stands; the picture behind it goes on
      }
    },
    [connect, say],
  );

  const changeMode = (to: ScanMode) => {
    setSeen(null);
    setPairNote('');
    setMode(to);
  };

  // ------------------------------------------------------------------ the measured size

  const fill = (m: Measured, u: LengthUnit) => {
    setSizes([m.length, m.width, m.height].map((v) => number(fromMeters(u, v), u.places)));
  };

  const openResult = (m: Measured) => {
    sendToken.current++;
    setMeasured(m);
    setAdjusting(false);
    setSending(false);
    setSent(false);
    setPalletChecked(false);
    setNote(null);
  };

  /** Take the numbers typed over the scanned ones; null, with a note, when they are no size. */
  const apply = (): Measured | null => {
    const m = measured;
    if (m == null) {
      return null;
    }
    const v: number[] = [];
    for (let i = 0; i < 3; i++) {
      const typed = sizes[i].trim().replace(',', '.');
      v[i] = toMeters(unit, /^\d*\.?\d+$|^\d+\.$/.test(typed) ? parseFloat(typed) : NaN);
      if (!(v[i] >= 0.01 && v[i] <= 4.0)) {
        setNote({ text: 'Length, width and height are needed: all three, between 1 cm and 4 m.', ok: false });
        return null;
      }
    }
    setNote(null);
    if (Math.abs(v[0] - m.length) > 5e-4 || Math.abs(v[1] - m.width) > 5e-4 || Math.abs(v[2] - m.height) > 5e-4) {
      // the longer side of the footprint is the length
      const changed: Measured = {
        length: Math.max(v[0], v[1]),
        width: Math.min(v[0], v[1]),
        height: v[2],
        quality: 'adjusted',
        qualityLabel: 'Adjusted by hand',
        spread: null,
        looks: m.looks,
      };
      setMeasured(changed);
      return changed;
    }
    return m;
  };

  const chooseUnit = (u: LengthUnit) => {
    let m = measured;
    if (adjusting) {
      m = apply();
      if (m == null) {
        return;
      }
    }
    setUnit(u);
    unitChosen.current = true;
    AsyncStorage.setItem('unit', u.sign).catch(() => {});
    if (m != null) {
      fill(m, u);
    }
  };

  const scanAgain = (next: boolean) => {
    if (next) {
      setName('');
      setCode('');
      setQuantity('1');
    }
    closeResult();
    resetScan();
    setSeen(null);
    setPollKick((k) => k + 1);
  };

  const send = async () => {
    const m = measured;
    if (m == null) {
      return;
    }
    if (desk == null || target.kind === 'none') {
      const words =
        'Length ' + format(unit, m.length) + ', width ' + format(unit, m.width) + ', height ' + format(unit, m.height) +
        ', volume ' + number(cubicFeet(cubicMeters(m.length, m.width, m.height)), 2) + ' ft\u00b3 (' +
        number(cubicMeters(m.length, m.width, m.height), 4) + ' m\u00b3)';
      await Clipboard.setStringAsync(words).catch(() => {});
      setNote({ text: 'Copied. No computer is connected, so the size is recorded nowhere: tap Computer on the camera screen to connect.', ok: true });
      setSent(true);
      return;
    }
    const boxName = name.trim();
    const boxCode = code.trim();
    let pieces = 1;
    if (target.kind === 'new') {
      pieces = /^\d+$/.test(quantity.trim()) ? parseInt(quantity.trim(), 10) : 0;
      if (boxName === '' || pieces < 1 || pieces > 9999) {
        setNote({ text: boxName === '' ? 'Give the box a name, so that it can be found in the freight list.' : 'The quantity is a whole number from 1 to 9999.', ok: false });
        return;
      }
    }
    setSending(true);
    setNote(null);
    Keyboard.dismiss();
    const what = target.kind;
    const check = what === 'pallet' && !palletChecked;
    const token = ++sendToken.current;
    const a =
      what === 'request' ? await Desk.answerScan(desk, target.id, m)
      : what === 'pallet' ? await Desk.measurePallet(desk, target.id, m, check)
      : await Desk.addBox(desk, boxName, boxCode, pieces, m);
    if (token !== sendToken.current) {
      return;
    }
    setSending(false);
    if (a.ok && check) {
      setPalletChecked(true);                            // the computer has said what the plan makes of it; recording is the next tap
      setNote({ text: a.message + ' Nothing is recorded yet.', ok: !a.review });
    } else {
      setNote({ text: a.message, ok: a.ok });
      if (a.ok) {
        setSent(true);
      }
    }
  };

  // the back key of an Android phone closes what is open
  useEffect(() => {
    const back = BackHandler.addEventListener('hardwareBackPress', () => {
      if (live.current.sheet) {
        closeResult();
        return true;
      }
      if (live.current.mode === 'pair') {
        setMode('scan');
        return true;
      }
      return false;
    });
    return () => back.remove();
  }, [closeResult]);

  // ------------------------------------------------------------------ what the screen says

  const sheet = measured != null;
  let chip: string;
  if (desk != null) {
    if (!reached) {
      chip = 'The computer at ' + Desk.shown(desk) + ' is not reached';
    } else if (target.kind === 'request') {
      chip = 'For the computer: ' + (target.title === '' ? 'the size it waits for' : target.title);
    } else if (target.kind === 'pallet') {
      chip = 'Measured size of ' + target.title;
    } else {
      chip = 'A new line of the freight list' + (project == null || project === '' ? '' : ' · ' + project);
    }
  } else {
    chip = 'No computer connected: the size is shown here only';
  }
  const chipColor = desk != null && !reached ? colors.yellow : colors.mutedFg;

  const sides = (a: number, b: number, h: number) => format(unit, Math.max(a, b)) + '  ×  ' + format(unit, Math.min(a, b)) + '  ×  ' + format(unit, h);

  let hint = '';
  let hintColor = colors.fg;
  let liveWords = '';
  let ready: Measured | null = null;
  if (mode === 'pair') {
    hint = "Point the camera at the code on the computer's screen";
    liveWords = pairNote;
  } else if (mode === 'manual') {
    const manual = seen?.manual;
    const set = manual?.set ?? 0;
    hint = manual?.refusal ?? (manual?.done ? 'Check the frame against the box, then confirm' : MANUAL_STEPS[Math.min(3, set)]);
    hintColor = manual?.refusal != null ? colors.yellow : colors.fg;
    ready = manual?.done ? (manual.measurement ?? null) : null;
    if (seen != null && manual != null) {
      liveWords = manual.done ? sides(seen.a, seen.b, seen.h) : set >= 3 ? format(unit, Math.max(seen.a, seen.b)) + '  ×  ' + format(unit, Math.min(seen.a, seen.b)) : '';
    }
  } else if (seen != null) {
    hint = seen.hint;
    hintColor = seen.look === 'stable' ? colors.green : seen.look === 'unreliable' ? colors.red : colors.fg;
    ready = seen.measurement;
    if (!seen.box) {
      liveWords = seen.depth ? '' : 'This phone has no depth sensor: the box needs print or labels to be found';
    } else if (seen.measurement != null) {
      liveWords = sides(seen.measurement.length, seen.measurement.width, seen.measurement.height);
    } else {
      liveWords = 'Measuring…';
    }
  }
  const progress = mode === 'scan' && seen != null ? Math.max(0, Math.min(1, seen.progress)) : 0;
  const controls = !sheet && notice == null;

  return (
    <View style={styles.root}>
      <ScanBoxView
        style={StyleSheet.absoluteFill}
        running={running}
        mode={mode}
        unit={unit.sign}
        aim={!sheet && (mode === 'manual' || (mode === 'scan' && !(seen?.box ?? false)))}
        tappable={!sheet && notice == null}
        torch={torch && running}
        onShown={onShown}
        onFailure={onFailure}
      />

      {!sheet && (
        <View style={[styles.top, { top: insets.top + 8 }]} pointerEvents="box-none">
          <View style={styles.bar}>
            <View style={styles.chip}>
              <Text style={[styles.chipText, { color: chipColor }]} numberOfLines={3}>
                {chip}
              </Text>
            </View>
            <Button words="Computer" small height={40} style={{ width: 96 }} onPress={computer} />
            <Button words="Light" small height={40} style={{ width: 64 }} selected={torch} onPress={() => setTorch(!torch)} />
          </View>
          {notice == null && hint !== '' && (
            <View style={styles.hint}>
              <Text style={[styles.hintText, { color: hintColor }]}>{hint}</Text>
            </View>
          )}
          {notice == null && mode === 'scan' && (
            <View style={styles.track}>
              <View style={[styles.fill, { width: `${progress * 100}%` }]} />
            </View>
          )}
          {toast != null && (
            <View style={styles.toast}>
              <Text style={styles.toastText}>{toast}</Text>
            </View>
          )}
        </View>
      )}

      {controls && (
        <View style={[styles.controls, { paddingBottom: insets.bottom + 12 }]}>
          {liveWords !== '' && <Text style={styles.live}>{liveWords}</Text>}
          {mode === 'manual' && (
            <View style={styles.row}>
              <Button words="Set corner" primary height={52} style={styles.grow} onPress={() => setCorner(1)} />
              <Button words="Undo corner" height={52} style={styles.grow} onPress={() => setCorner(-1)} />
            </View>
          )}
          <View style={styles.row}>
            <Button
              words={mode === 'pair' ? 'Stop looking' : 'Rescan'}
              height={52}
              style={styles.grow}
              onPress={() => {
                if (mode === 'pair') {
                  changeMode('scan');
                } else {
                  resetScan();
                  setSeen(null);
                }
              }}
            />
            {mode !== 'pair' && (
              <Button
                words={mode === 'manual' ? 'Find it automatically' : 'Set corners by hand'}
                height={52}
                style={styles.grow}
                onPress={() => {
                  resetScan();
                  changeMode(mode === 'manual' ? 'scan' : 'manual');
                }}
              />
            )}
          </View>
          {mode !== 'pair' && (
            <Button
              words="Confirm Measurements"
              primary
              height={56}
              disabled={ready == null}
              onPress={() => {
                if (ready != null) {
                  openResult(ready);
                }
              }}
            />
          )}
        </View>
      )}

      {measured != null && (
        <KeyboardAvoidingView style={styles.sheetHolder} behavior="padding" pointerEvents="box-none">
          <View style={[styles.sheet, { maxHeight: '92%' }]}>
            <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: 16, paddingTop: 20, paddingBottom: insets.bottom + 20 }}>
              <Text style={styles.title}>Measured size</Text>
              <Text style={[styles.chipText, { marginTop: 2 }]}>{chip}</Text>

              <View style={[styles.row, { marginTop: 12, gap: 6 }]}>
                {UNITS.map((u) => (
                  <Button key={u.sign} words={u.word} small height={40} style={styles.grow} selected={u.sign === unit.sign} onPress={() => chooseUnit(u)} />
                ))}
              </View>

              {adjusting
                ? ['Length', 'Width', 'Height'].map((label, i) => (
                    <View key={label} style={[styles.valueRow, { marginTop: i === 0 ? 12 : 6 }]}>
                      <Text style={styles.valueName}>{label + ' (' + unit.sign + ')'}</Text>
                      <Field
                        value={sizes[i]}
                        numbers
                        keyboard="decimal-pad"
                        style={{ width: 150 }}
                        right
                        onChange={(t) => setSizes(sizes.map((old, at) => (at === i ? t : old)))}
                      />
                    </View>
                  ))
                : (
                  <>
                    <Value label="Length" value={format(unit, measured.length)} top={14} />
                    <Value label="Width" value={format(unit, measured.width)} />
                    <Value label="Height" value={format(unit, measured.height)} />
                    <Value label="Volume" value={number(cubicFeet(cubicMeters(measured.length, measured.width, measured.height)), 2) + ' ft\u00b3'} />
                    <Text style={styles.small}>
                      {number(cubicMeters(measured.length, measured.width, measured.height), 4) + ' m\u00b3  ·  ' +
                        formatVolume(unit.sign === 'ft' || unit.sign === 'm' ? unitOf('in') : unit, cubicMeters(measured.length, measured.width, measured.height))}
                    </Text>
                    <Value label="Scan quality" value={measured.qualityLabel} />
                    {measured.spread != null && (
                      <Text style={[styles.words, { marginTop: 8 }]}>
                        {'The looks of this scan lay within ±' + format(unit, measured.spread) + ' of each other (' + measured.looks +
                          ' looks). That says how steady the scan was, not how exact it is: check a box against a tape measure now and then.'}
                      </Text>
                    )}
                    {measured.quality === 'low' && (
                      <Callout words="The scan was not steady yet when it was confirmed. Scan again and move slowly around the box for a better size." />
                    )}
                    {measured.quality === 'manual' && <Callout words="From corners set by hand. The size is as good as the corners were set." />}
                    {measured.quality === 'adjusted' && <Callout words="The numbers were changed by hand after the scan." />}
                  </>
                )}

              {target.kind === 'new' && desk != null && !adjusting && !sent && (
                <>
                  <Field value={name} hint="Name of the box" capitalize="sentences" style={{ marginTop: 14 }} onChange={setName} />
                  <View style={[styles.row, { marginTop: 8 }]}>
                    <Field value={code} hint="Code or SKU (optional)" style={styles.grow} onChange={setCode} />
                    <Field value={quantity} hint="Quantity" numbers keyboard="number-pad" style={{ width: 110 }} onChange={setQuantity} />
                  </View>
                </>
              )}

              {note != null && <Callout words={note.text} ok={note.ok} top={12} />}

              {adjusting ? (
                <>
                  <Button
                    words="Use these numbers"
                    primary
                    height={56}
                    style={{ marginTop: 14 }}
                    onPress={() => {
                      if (apply() != null) {
                        setAdjusting(false);
                        Keyboard.dismiss();
                      }
                    }}
                  />
                  <Button
                    words="Back to the scanned size"
                    height={56}
                    style={{ marginTop: 8 }}
                    onPress={() => {
                      setAdjusting(false);
                      setNote(null);
                      Keyboard.dismiss();
                    }}
                  />
                </>
              ) : (
                <>
                  {sent ? (
                    <Button words="Scan Next Box" primary height={56} style={{ marginTop: 14 }} onPress={() => scanAgain(true)} />
                  ) : (
                    <Button
                      words={sending ? 'Sending…' : target.kind === 'pallet' && palletChecked ? 'Record this size' : 'Confirm Measurements'}
                      primary
                      height={56}
                      style={{ marginTop: 14 }}
                      disabled={sending}
                      onPress={send}
                    />
                  )}
                  <View style={[styles.row, { marginTop: 8 }]}>
                    <Button
                      words="Adjust Measurements"
                      height={52}
                      style={styles.grow}
                      disabled={sending || sent}
                      onPress={() => {
                        fill(measured, unit);
                        setAdjusting(true);
                        setNote(null);
                        setPalletChecked(false);
                      }}
                    />
                    <Button words="Scan Again" height={52} style={styles.grow} disabled={sending} onPress={() => scanAgain(false)} />
                  </View>
                  {sent ? (
                    <Button words="Done" height={52} style={{ marginTop: 8 }} onPress={closeResult} />
                  ) : (
                    <View style={[styles.row, { marginTop: 8 }]}>
                      <Button words="Scan Next Box" height={52} style={styles.grow} onPress={() => scanAgain(true)} />
                      <Button words="Cancel" height={52} style={styles.grow} onPress={closeResult} />
                    </View>
                  )}
                </>
              )}
            </ScrollView>
          </View>
        </KeyboardAvoidingView>
      )}

      {notice != null && !sheet && (
        <View style={styles.noticeHolder} pointerEvents="box-none">
          <View style={styles.notice}>
            <Text style={styles.title}>{notice.title}</Text>
            <Text style={[styles.words, { fontSize: 15 }]}>{notice.body}</Text>
            <Button words={notice.first} primary height={52} onPress={notice.onFirst} />
            {notice.second != null && notice.onSecond != null && <Button words={notice.second} height={52} onPress={notice.onSecond} />}
          </View>
        </View>
      )}
    </View>
  );
}

// ------------------------------------------------------------------ the parts of the screen

/** A button of the program: filled with its blue (primary or selected) or outlined. */
function Button(props: {
  words: string;
  onPress: () => void;
  primary?: boolean;
  selected?: boolean;
  disabled?: boolean;
  small?: boolean;
  height: number;
  style?: StyleProp<ViewStyle>;
}) {
  const filled = props.primary === true || props.selected === true;
  return (
    <Pressable
      disabled={props.disabled}
      onPress={props.onPress}
      style={({ pressed }) => [
        styles.button,
        {
          height: props.height,
          backgroundColor: filled ? colors.primary : colors.secondary,
          borderColor: filled ? colors.primary : colors.input,
          opacity: props.disabled ? 0.45 : pressed ? 0.7 : 1,
        },
        props.style,
      ]}>
      <Text style={[styles.buttonText, { color: filled ? '#ffffff' : colors.fg, fontSize: props.small ? 13.5 : 16 }]} numberOfLines={1} adjustsFontSizeToFit minimumFontScale={0.7}>
        {props.words}
      </Text>
    </Pressable>
  );
}

function Field(props: {
  value: string;
  onChange: (text: string) => void;
  hint?: string;
  numbers?: boolean;
  right?: boolean;
  keyboard?: 'default' | 'decimal-pad' | 'number-pad';
  capitalize?: 'none' | 'sentences';
  style?: StyleProp<ViewStyle>;
}) {
  return (
    <View style={[styles.field, props.style]}>
      <TextInput
        value={props.value}
        onChangeText={props.onChange}
        placeholder={props.hint}
        placeholderTextColor={colors.hintFg}
        keyboardType={props.keyboard ?? 'default'}
        keyboardAppearance="dark"
        autoCapitalize={props.capitalize ?? 'none'}
        autoCorrect={false}
        returnKeyType="done"
        selectionColor={colors.primary}
        style={[styles.fieldText, { fontFamily: props.numbers ? fonts.numbers : fonts.regular, textAlign: props.right ? 'right' : 'left' }]}
      />
    </View>
  );
}

function Value(props: { label: string; value: string; top?: number }) {
  return (
    <View style={[styles.valueRow, { marginTop: props.top ?? 8 }]}>
      <Text style={styles.valueName}>{props.label}</Text>
      <Text style={styles.value}>{props.value}</Text>
    </View>
  );
}

function Callout(props: { words: string; ok?: boolean; top?: number }) {
  const color = props.ok ? '63,174,111' : '242,169,15';
  return (
    <View style={[styles.callout, { marginTop: props.top ?? 10, backgroundColor: `rgba(${color},0.14)`, borderColor: `rgba(${color},0.5)` }]}>
      <Text style={[styles.words, { color: colors.fg, fontSize: 14 }]}>{props.words}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: colors.bg },
  top: { position: 'absolute', left: 12, right: 12, gap: 10 },
  bar: { flexDirection: 'row', alignItems: 'flex-start', gap: 8 },
  chip: { flex: 1, backgroundColor: colors.scrim, borderRadius: 12, paddingHorizontal: 12, paddingVertical: 8 },
  chipText: { fontFamily: fonts.regular, fontSize: 13, color: colors.mutedFg },
  hint: { backgroundColor: colors.scrim, borderRadius: 14, paddingHorizontal: 14, paddingVertical: 10 },
  hintText: { fontFamily: fonts.medium, fontSize: 18, textAlign: 'center' },
  track: { height: 4, borderRadius: 2, backgroundColor: 'rgba(255,255,255,0.2)', overflow: 'hidden' },
  fill: { height: 4, backgroundColor: colors.primary },
  toast: { backgroundColor: colors.popover, borderColor: colors.border, borderWidth: 1, borderRadius: 12, paddingHorizontal: 14, paddingVertical: 10 },
  toastText: { fontFamily: fonts.regular, fontSize: 15, color: colors.fg, textAlign: 'center' },
  controls: {
    position: 'absolute', left: 0, right: 0, bottom: 0, backgroundColor: colors.card,
    borderTopLeftRadius: 20, borderTopRightRadius: 20, paddingTop: 14, paddingHorizontal: 16, gap: 10,
  },
  live: { fontFamily: fonts.numbers, fontSize: 17, color: colors.fg, textAlign: 'center' },
  row: { flexDirection: 'row', gap: 8 },
  grow: { flex: 1 },
  sheetHolder: { position: 'absolute', left: 0, right: 0, top: 0, bottom: 0, justifyContent: 'flex-end' },
  sheet: { backgroundColor: colors.card, borderTopLeftRadius: 20, borderTopRightRadius: 20 },
  title: { fontFamily: fonts.medium, fontSize: 20, color: colors.fg },
  valueRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 },
  valueName: { fontFamily: fonts.regular, fontSize: 16, color: colors.mutedFg, flexShrink: 1 },
  value: { fontFamily: fonts.numbers, fontSize: 22, color: colors.fg, textAlign: 'right' },
  small: { fontFamily: fonts.numbers, fontSize: 13, color: colors.mutedFg, textAlign: 'right' },
  words: { fontFamily: fonts.regular, fontSize: 13, color: colors.mutedFg },
  callout: { borderWidth: 1, borderRadius: 10, paddingHorizontal: 12, paddingVertical: 10 },
  noticeHolder: { position: 'absolute', left: 0, right: 0, top: 0, bottom: 0, justifyContent: 'center', paddingHorizontal: 20 },
  notice: { backgroundColor: colors.popover, borderColor: colors.border, borderWidth: 1, borderRadius: 16, padding: 20, gap: 12 },
  button: { borderRadius: 12, borderWidth: 1, alignItems: 'center', justifyContent: 'center', paddingHorizontal: 10 },
  buttonText: { fontFamily: fonts.medium },
  field: { height: 48, borderRadius: 10, borderWidth: 1, borderColor: colors.input, backgroundColor: colors.secondary, paddingHorizontal: 12, justifyContent: 'center' },
  fieldText: { fontSize: 17, color: colors.fg, padding: 0 },
});
