/** The four units a measured size is shown in. Everything is measured and kept in metres. */
export type LengthUnit = {
  /** The sign written after a number. */
  sign: 'in' | 'ft' | 'cm' | 'm';
  /** The unit as a word, for a button. */
  word: string;
  /** One of this unit in metres. */
  meters: number;
  /** Decimal places a length is written with. */
  places: number;
};

export const UNITS: LengthUnit[] = [
  { sign: 'in', word: 'inches', meters: 0.0254, places: 1 },
  { sign: 'ft', word: 'feet', meters: 0.3048, places: 2 },
  { sign: 'cm', word: 'centimeters', meters: 0.01, places: 1 },
  { sign: 'm', word: 'meters', meters: 1.0, places: 3 },
];

/** The unit of a sign; inches for a sign that is none. */
export function unitOf(sign: string | null | undefined): LengthUnit {
  const wanted = (sign ?? '').toLowerCase();
  return UNITS.find((u) => u.sign === wanted) ?? UNITS[0];
}

export function number(value: number, places: number): string {
  return value.toFixed(places);
}

export function fromMeters(u: LengthUnit, m: number): number {
  return m / u.meters;
}

export function toMeters(u: LengthUnit, value: number): number {
  return value * u.meters;
}

/** A length in a unit with its sign: `23.6 in`. */
export function format(u: LengthUnit, m: number): string {
  return number(fromMeters(u, m), u.places) + ' ' + u.sign;
}

/** The volume of a box in a unit cubed with its sign: `1234 in³`. */
export function formatVolume(u: LengthUnit, cubicMeters: number): string {
  const v = cubicMeters / (u.meters * u.meters * u.meters);
  const p = v >= 1000 ? 0 : v >= 100 ? 1 : v >= 1 ? 2 : 4;
  return number(v, p) + ' ' + u.sign + '\u00b3';
}

export const CUBIC_FEET_PER_CUBIC_METER = 1.0 / (0.3048 * 0.3048 * 0.3048);

export function cubicMeters(length: number, width: number, height: number): number {
  return length * width * height;
}

export function cubicFeet(m3: number): number {
  return m3 * CUBIC_FEET_PER_CUBIC_METER;
}
