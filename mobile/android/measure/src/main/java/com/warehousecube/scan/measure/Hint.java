package com.warehousecube.scan.measure;

/** What the user is told to do next, in the words shown on the camera. */
public enum Hint {
    START("Move the phone slowly from side to side"),
    AIM("Aim at the top of the box"),
    CLOSER("Move closer"),
    FARTHER("Move farther away"),
    TOP_AND_SIDES("Show the top and two sides of the box"),
    AROUND("Move slowly around the box"),
    LIGHT("Improve lighting"),
    STEADY("Hold steady"),
    SLOWER("Move more slowly"),
    WHOLE_TOP("Part of the box is hidden. Show its whole top"),
    NOT_A_BOX("No flat, level top here. Aim at the top of a box"),
    TOO_SMALL("This is too small to measure"),
    TOO_LARGE("This is too large to measure"),
    UNRELIABLE("The measurement is not reliable. Scan again"),
    DONE("Measurement complete");

    public final String text;

    Hint(String text) {
        this.text = text;
    }
}
