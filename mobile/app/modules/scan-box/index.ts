import { requireNativeModule, requireNativeView } from 'expo';
import * as React from 'react';
import { StyleProp, ViewStyle } from 'react-native';

/** A measured box: three sides in metres, and how the scan that gave them went. */
export type Measured = {
  length: number;
  width: number;
  height: number;
  /** high, medium, low, manual or adjusted: the word the computer is told. */
  quality: string;
  qualityLabel: string;
  /** How far the looks of the scan lay apart at most, metres; null when there were no repeated looks. */
  spread: number | null;
  looks: number;
};

/** What the camera sees, told about ten times a second. */
export type Shown = {
  look: 'searching' | 'scanning' | 'stable' | 'unreliable';
  hint: string;
  progress: number;
  /** A box is drawn on the picture. */
  box: boolean;
  a: number;
  b: number;
  h: number;
  /** The phone gives a depth image (LiDAR, or ARCore's depth). */
  depth: boolean;
  tracking: boolean;
  measurement: Measured | null;
  /** Corners set by hand; null in the other modes. */
  manual: { set: number; done: boolean; refusal: string | null; measurement: Measured | null } | null;
  /** The text of a QR code that was read while looking for the computer. */
  code: string | null;
};

export type Failure = {
  kind: 'camera' | 'unsupported' | 'install' | 'stopped' | 'trouble';
  title: string;
  message: string;
};

export type ScanMode = 'scan' | 'manual' | 'pair' | 'hold';

export type ScanBoxViewProps = {
  style?: StyleProp<ViewStyle>;
  running: boolean;
  mode: ScanMode;
  /** in, ft, cm or m: the unit of the sizes drawn on the box. */
  unit: string;
  /** Draw the aiming mark in the middle. */
  aim: boolean;
  /** A tap on the picture means "measure this one". */
  tappable: boolean;
  torch: boolean;
  onShown: (event: { nativeEvent: Shown }) => void;
  onFailure: (event: { nativeEvent: Failure }) => void;
};

const NativeView: React.ComponentType<ScanBoxViewProps> = requireNativeView('ScanBox');

const native = requireNativeModule<{
  reset(): Promise<void>;
  corner(what: number): Promise<void>;
}>('ScanBox');

/** The camera with the box drawn on it: ARKit on an iPhone, ARCore on an Android phone. */
export function ScanBoxView(props: ScanBoxViewProps) {
  return React.createElement(NativeView, props);
}

/** Start again with nothing known of any box. */
export function resetScan(): void {
  native.reset().catch(() => {});
}

/** Set a corner where the middle of the picture points (1), or take the last one back (-1). */
export function setCorner(what: 1 | -1): void {
  native.corner(what).catch(() => {});
}
