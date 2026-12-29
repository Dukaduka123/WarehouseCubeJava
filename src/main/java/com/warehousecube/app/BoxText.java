package com.warehousecube.app;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;

/**
 * What is printed on a box, read from a photo: the text, by the text recognition that is part
 * of Windows, and in it the weights that are written with their unit.
 *
 * <p>Nothing leaves the computer: the photo goes to a file in the temporary folder, Windows
 * reads it (through PowerShell, which every Windows has), and the file is deleted. Where there
 * is no such recognition (another system, no language installed for it) {@link #read} says so
 * and the loader types the weight.
 *
 * <p>A weight is only ever taken from text that says it: a number with kg or lb beside it.
 * Nothing is worked out, nothing is assumed, and a number without a unit is not a weight.
 */
public final class BoxText {
    private BoxText() {
    }

    /** What was read. {@code available} false: nothing could be read, and {@code why} says why. */
    public record Read(boolean available, String why, List<String> lines) {
    }

    /**
     * A weight written on the box.
     *
     * @param kg      the weight in kilograms
     * @param value   the number as it is written
     * @param unit    "kg" or "lb"
     * @param kind    "gross", "net" or "" when the text does not say which
     * @param snippet the line it stands in
     */
    public record Weight(double kg, String value, String unit, String kind, String snippet) {
    }

    static final String NOT_HERE = "This computer cannot read text from a photo: that needs Windows.";
    static final String NO_LANGUAGE = "Windows has no language installed for reading text from pictures. "
            + "(Settings, Time & language, Language & region: add the optional feature for text recognition to a language.)";
    static final String FAILED = "Windows could not read the text of the photo.";

    // The recognition of Windows, asked through PowerShell. It prints one line "LINE text" for every line it reads.
    private static final String SCRIPT = String.join("\n",
            "$ErrorActionPreference = 'Stop'",
            "try {",
            "Add-Type -AssemblyName System.Runtime.WindowsRuntime",
            "$null = [Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime]",
            "$null = [Windows.Graphics.Imaging.BitmapDecoder, Windows.Foundation, ContentType = WindowsRuntime]",
            "$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]",
            "$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and "
                    + "$_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]",
            "function Wait-Op($op, $type) { $t = $asTask.MakeGenericMethod($type).Invoke($null, @($op)); $t.Wait(-1) | Out-Null; $t.Result }",
            "$engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages()",
            "if ($null -eq $engine) { $all = [Windows.Media.Ocr.OcrEngine]::AvailableRecognizerLanguages; "
                    + "if ($all.Count -gt 0) { $engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage($all[0]) } }",
            "if ($null -eq $engine) { [Console]::Out.WriteLine('NOENGINE'); exit 0 }",
            "$file = Wait-Op ([Windows.Storage.StorageFile]::GetFileFromPathAsync($env:WAREHOUSECUBE_OCR_IMAGE)) ([Windows.Storage.StorageFile])",
            "$stream = Wait-Op ($file.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])",
            "$decoder = Wait-Op ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder])",
            "$bitmap = Wait-Op ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])",
            "$result = Wait-Op ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult])",
            "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8",
            "foreach ($line in $result.Lines) { [Console]::Out.WriteLine('LINE ' + $line.Text) }",
            "[Console]::Out.WriteLine('DONE')",
            "$stream.Dispose()",
            "} catch { [Console]::Out.WriteLine('FAILED ' + $_.Exception.Message); exit 0 }");

    /** Read the text of a photo. Takes about a second. */
    public static Read read(BufferedImage image) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows")) {
            return new Read(false, NOT_HERE, List.of());
        }
        Path file = null;
        Process process = null;
        try {
            file = Files.createTempFile("warehousecube-photo-", ".png");
            if (!ImageIO.write(image, "png", file.toFile())) {
                return new Read(false, FAILED, List.of());
            }
            String encoded = Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_16LE));
            ProcessBuilder builder = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-NoLogo", "-EncodedCommand", encoded);
            builder.environment().put("WAREHOUSECUBE_OCR_IMAGE", file.toAbsolutePath().toString());
            builder.redirectErrorStream(true);
            process = builder.start();
            process.getOutputStream().close();
            Process running = process;
            byte[][] said = new byte[1][];
            Thread reader = new Thread(() -> {
                try {
                    said[0] = running.getInputStream().readAllBytes();
                } catch (IOException e) {
                    said[0] = new byte[0];
                }
            }, "box-text");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(25, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Read(false, FAILED, List.of());
            }
            reader.join(2000);
            return parse(said[0] == null ? "" : new String(said[0], StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new Read(false, FAILED, List.of());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return new Read(false, FAILED, List.of());
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);                 // the photo is not kept
                } catch (IOException e) {
                    file.toFile().deleteOnExit();
                }
            }
        }
    }

    /** What the helper printed, as an answer. */
    static Read parse(String printed) {
        List<String> lines = new ArrayList<>();
        boolean done = false;
        for (String line : printed.split("\\R")) {
            if (line.startsWith("LINE ")) {
                String text = line.substring(5).strip();
                if (!text.isEmpty() && lines.size() < 200) {
                    lines.add(text.length() > 200 ? text.substring(0, 200) : text);
                }
            } else if (line.equals("DONE")) {
                done = true;
            } else if (line.equals("NOENGINE")) {
                return new Read(false, NO_LANGUAGE, List.of());
            }
        }
        return done ? new Read(true, "", lines) : new Read(false, FAILED, List.of());
    }

    // a number (1,250 or 16.1 or 16,1) and, right after it, the unit
    private static final Pattern WEIGHT = Pattern.compile(
            "(?<![\\d.,])(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,3})?|\\d{1,5}(?:[.,]\\d{1,3})?)\\s?(kgs?|kilograms?|kilos?|lbs?|pounds?)(?![a-z])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern GROSS = Pattern.compile("(gross|brutto|\\bg\\.?\\s?w\\.?(?![a-z]))", Pattern.CASE_INSENSITIVE);
    private static final Pattern NET = Pattern.compile("(\\bnet\\b|\\bnett\\b|netto|\\bn\\.?\\s?w\\.?(?![a-z]))", Pattern.CASE_INSENSITIVE);

    /**
     * The weights written in these lines, gross weights first, then those the text does not
     * name, then net weights; the same weight written twice (in lb and in kg) once. At most six.
     */
    public static List<Weight> weights(List<String> lines) {
        List<Weight> found = new ArrayList<>();
        for (String line : lines) {
            Matcher m = WEIGHT.matcher(line);
            while (m.find()) {
                String number = m.group(1);
                String plain = number.matches("\\d{1,3}(,\\d{3})+(\\.\\d+)?") ? number.replace(",", "") : number.replace(',', '.');
                double value;
                try {
                    value = Double.parseDouble(plain);
                } catch (NumberFormatException e) {
                    continue;
                }
                String unit = m.group(2).toLowerCase(Locale.ROOT).startsWith("k") ? "kg" : "lb";
                double kg = unit.equals("kg") ? value : value * 0.45359237;
                if (!(kg > 0) || kg > 30000) {
                    continue;
                }
                // which weight it is: the nearest of the two words before the number, on the same line
                String before = line.substring(0, m.start());
                int gross = lastEnd(GROSS, before);
                int net = lastEnd(NET, before);
                String kind = gross < 0 && net < 0 ? "" : gross > net ? "gross" : "net";
                found.add(new Weight(kg, number, unit, kind, line));
            }
        }
        List<Weight> out = new ArrayList<>();
        for (String kind : List.of("gross", "", "net")) {
            for (Weight w : found) {
                if (!w.kind().equals(kind)) {
                    continue;
                }
                boolean twice = false;
                for (Weight o : out) {
                    twice |= o.kind().equals(kind) && Math.abs(o.kg() - w.kg()) <= 0.011 * Math.max(o.kg(), w.kg());
                }
                if (!twice && out.size() < 6) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    private static int lastEnd(Pattern p, String text) {
        Matcher m = p.matcher(text);
        int end = -1;
        while (m.find()) {
            end = m.end();
        }
        return end;
    }
}
