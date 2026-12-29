package io.github.adit12t.submission.intake;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Reads a scanned page with Tesseract, the open-source OCR (Optical Character Recognition) program. It works on this
 * computer, so no document leaves it. It reads the picture of the page, so it cannot see text that a person cannot see.
 */
@Component
public class ScanReader {
    private static final int DPI = 250;
    private static final long MAX_PIXELS = 30_000_000;
    private final String program;
    private final boolean available;

    public ScanReader(@Value("${app.ocr-program:tesseract}") String program) {
        this.program = program;
        this.available = !program.isBlank() && works(program);
    }

    public boolean available() { return available; }

    public String read(PDDocument doc, int page) throws IOException {
        var box = doc.getPage(page).getCropBox();
        double scale = DPI / 72.0;
        if (box.getWidth() * scale * box.getHeight() * scale > MAX_PIXELS) throw new IOException("the page is too large");
        Path dir = Files.createTempDirectory("scan");
        Path image = dir.resolve("page.png"), out = dir.resolve("text.txt");
        try {
            ImageIO.write(new PDFRenderer(doc).renderImageWithDPI(page, DPI, ImageType.GRAY), "png", image.toFile());
            // The arguments are fixed. Nothing from the document is part of the command.
            Process p = new ProcessBuilder(program, image.toString(), out.toString().replaceAll("\\.txt$", ""), "-l", "eng", "--psm", "6", "--dpi", String.valueOf(DPI),
                    "-c", "preserve_interword_spaces=1").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!p.waitFor(60, TimeUnit.SECONDS)) throw new IOException("reading the scan took too long");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            } finally {
                p.destroyForcibly();
            }
            if (p.exitValue() != 0) throw new IOException("the scan could not be read");
            return Files.readString(out, StandardCharsets.UTF_8).replace("\f", "");
        } finally {
            Files.deleteIfExists(image);
            Files.deleteIfExists(out);
            Files.deleteIfExists(dir);
        }
    }

    private static boolean works(String program) {
        try {
            Process p = new ProcessBuilder(program, "--version").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;   // not installed: scans are then reported as unreadable
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
