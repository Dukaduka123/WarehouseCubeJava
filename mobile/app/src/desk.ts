import { Measured } from '../modules/scan-box';

/**
 * The address the desktop program shows for phones: `http://<address>:<port>/l/<token>/`.
 * Only such an address is accepted, and only on a local network (10.x, 172.16–31.x, 192.168.x):
 * a code from anywhere else, or a link someone made up, is not an address the app talks to.
 */
export type DeskAddress = {
  host: string;
  port: number;
  token: string;
};

const FORM = /^http:\/\/(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})\/l\/([A-Za-z0-9_-]{16,64})\/?(?:[?#].*)?$/;

/** The address in a text (what a QR code or a link holds); null when it is none. */
export function parseAddress(text: string | null | undefined): DeskAddress | null {
  if (text == null) {
    return null;
  }
  const m = FORM.exec(text.trim());
  if (m == null) {
    return null;
  }
  const part: number[] = [];
  for (let i = 0; i < 4; i++) {
    part[i] = parseInt(m[i + 1], 10);
    if (part[i] > 255) {
      return null;
    }
  }
  const local = part[0] === 10 || (part[0] === 192 && part[1] === 168) || (part[0] === 172 && part[1] >= 16 && part[1] <= 31);
  const port = parseInt(m[5], 10);
  if (!local || port < 1 || port > 65535) {
    return null;
  }
  return { host: part.join('.'), port, token: m[6] };
}

/** The address with the stroke at its end: requests are named after it. */
export function base(a: DeskAddress): string {
  return 'http://' + a.host + ':' + a.port + '/l/' + a.token + '/';
}

/** For showing: the computer without the token. */
export function shown(a: DeskAddress): string {
  return a.host + ':' + a.port;
}

/** What the desktop said to a request. */
export type Answer = {
  ok: boolean;
  /** The sentence of the desktop, or why it could not be reached. */
  message: string;
  /** For a pallet: whether the plan needs review because of the size. */
  review: boolean;
};

/** What the desktop waits for: the member `scan` of its state. */
export type ScanRequest = {
  id: string;
  title: string;
};

/** What the desktop shows the phone. */
export type DeskState = {
  ok: boolean;
  project: string | null;
  /** The length unit of the project: "in" or "cm". */
  lengthUnit: string | null;
  scan: ScanRequest | null;
};

export const UNREACHABLE =
  'The computer was not reached. The phone must be on the same network (the same Wi-Fi), ' +
  'and the page for phones must be switched on in WarehouseCube. Nothing was recorded.';

const NO_ANSWER = 'The computer did not answer. Look at its screen: it shows what is recorded.';

/** How long the computer is given to say how it stands, milliseconds. */
const STATE_MILLIS = 5000;
/** The desktop may take up to a minute to carry an action out. */
const ACTION_MILLIS = 70000;

function text(v: unknown): string | null {
  return typeof v === 'string' ? v : null;
}

async function request(a: DeskAddress, method: 'GET' | 'POST', what: string, body: unknown, millis: number): Promise<any> {
  const stop = new AbortController();
  const timer = setTimeout(() => stop.abort(), millis);
  try {
    const answer = await fetch(base(a) + what, {
      method,
      cache: 'no-store',
      redirect: 'manual',
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: stop.signal,
    });
    return JSON.parse(await answer.text());
  } finally {
    clearTimeout(timer);
  }
}

/** How the desktop stands; `ok` false when it was not reached or is not ready. */
export async function state(a: DeskAddress): Promise<DeskState> {
  try {
    const doc = await request(a, 'GET', 'state', undefined, STATE_MILLIS);
    if (doc == null || doc.ok !== true) {
      return { ok: false, project: null, lengthUnit: null, scan: null };
    }
    const id = text(doc.scan?.id);
    return {
      ok: true,
      project: text(doc.project),
      lengthUnit: text(doc.units?.length),
      scan: id == null ? null : { id, title: text(doc.scan?.title) ?? '' },
    };
  } catch {
    return { ok: false, project: null, lengthUnit: null, scan: null };
  }
}

/** Java's Math.rint: to the nearest whole number, a tie to the even one. */
function rint(x: number): number {
  const r = Math.round(x);
  return Math.abs(x % 1) === 0.5 && r % 2 !== 0 ? r - 1 : r;
}

/** Length, width and height in centimetres, to a tenth of a millimetre. */
export function size(m: Measured): Record<string, unknown> {
  return {
    length_cm: rint(m.length * 10000) / 100,
    width_cm: rint(m.width * 10000) / 100,
    height_cm: rint(m.height * 10000) / 100,
  };
}

async function post(a: DeskAddress, what: string, body: Record<string, unknown>): Promise<Answer> {
  // first whether the computer is there at all: then nothing has been sent when it is not
  try {
    await request(a, 'GET', 'state', undefined, STATE_MILLIS);
  } catch {
    return { ok: false, message: UNREACHABLE, review: false };
  }
  let doc: any;
  try {
    doc = await request(a, 'POST', what, body, ACTION_MILLIS);
  } catch {
    return { ok: false, message: NO_ANSWER, review: false };
  }
  if (doc == null || typeof doc !== 'object') {
    return { ok: false, message: 'The answer of the desktop program could not be read. Look at its screen: it shows what is recorded.', review: false };
  }
  const ok = doc.ok === true;
  const said = text(ok ? doc.message : doc.error) ?? (ok ? 'Recorded.' : 'The desktop program did not record it.');
  return { ok, message: said, review: doc.review === true };
}

/** Answer a scan the desktop asked for. */
export function answerScan(a: DeskAddress, requestId: string, m: Measured): Promise<Answer> {
  const body = size(m);
  body.request = requestId;
  body.quality = m.quality;
  if (m.spread != null) {
    body.spread_mm = rint(m.spread * 10000) / 10;
  }
  return post(a, 'scan', body);
}

/** A box for the freight list. */
export function addBox(a: DeskAddress, name: string, code: string, quantity: number, m: Measured): Promise<Answer> {
  const body = size(m);
  body.name = name;
  body.code = code;
  body.quantity = quantity;
  body.source = 'scan';
  return post(a, 'add_box', body);
}

/** The measured size of a pallet of the plan. `check`: only ask what the plan would say to it. */
export function measurePallet(a: DeskAddress, label: string, m: Measured, check: boolean): Promise<Answer> {
  const body = size(m);
  body.label = label;
  body.check = check;
  return post(a, 'measure', body);
}
