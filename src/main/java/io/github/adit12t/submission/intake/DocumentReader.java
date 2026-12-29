package io.github.adit12t.submission.intake;

import io.github.adit12t.submission.AppProperties;
import io.github.adit12t.submission.agent.InputGuard;
import io.github.adit12t.submission.domain.Model.Doc;
import io.github.adit12t.submission.domain.Model.DocKind;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Turns an attachment into pages of text. The bytes decide the type, not the file name. */
@Component
public class DocumentReader {
    private static final Pattern LOSS = Pattern.compile("loss (?:run|history|experience)|claims? (?:history|experience|listing)|total incurred", Pattern.CASE_INSENSITIVE);
    private final AppProperties props;
    private final ScanReader scans;

    public DocumentReader(AppProperties props, ScanReader scans) {
        this.props = props;
        this.scans = scans;
    }

    public Doc readBody(UUID submission, int round, InboundEmail mail) {
        List<String> pages = List.of(limit("Subject: " + mail.subject() + "\n" + withoutQuotedText(mail.body())));
        List<String> flags = new ArrayList<>(mail.flags());
        flags.addAll(InputGuard.scan(pages));
        return new Doc(UUID.randomUUID(), submission, "email body", DocKind.EMAIL, round, pages, flags);
    }

    public Doc read(UUID submission, int round, String name, byte[] content) {
        List<String> flags = new ArrayList<>();
        List<String> pages = List.of();
        try {
            if (startsWith(content, "%PDF-")) pages = pdf(content, flags);
            else pages = List.of(limit(text(content)));
            if (pages.stream().allMatch(String::isBlank)) flags.add("the file has no text (it can be a scan)");
        } catch (CharacterCodingException e) {
            flags.add("the file type is not supported");
        } catch (IOException | RuntimeException e) {
            flags.add("the file is damaged or protected");
        }
        if (pages.stream().allMatch(String::isBlank)) return new Doc(UUID.randomUUID(), submission, name, DocKind.UNREADABLE, round, List.of(), flags);
        flags.addAll(InputGuard.scan(pages));
        DocKind kind = LOSS.matcher(String.join("\n", pages)).results().count() > 0 && looksLikeLossRun(name, pages) ? DocKind.LOSS_RUN : DocKind.APPLICATION;
        return new Doc(UUID.randomUUID(), submission, name, kind, round, pages, flags);
    }

    /** An application can mention its loss history. A loss run has the words in its title or its file name. */
    private static boolean looksLikeLossRun(String name, List<String> pages) {
        String head = pages.getFirst().substring(0, Math.min(400, pages.getFirst().length()));
        return LOSS.matcher(head).find() || name.toLowerCase().replaceAll("[^a-z]", "").contains("loss");
    }

    private String text(byte[] content) throws CharacterCodingException {
        String s = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString();
        if (s.indexOf('\0') >= 0) throw new CharacterCodingException();
        return s;
    }

    private List<String> pdf(byte[] content, List<String> flags) throws IOException {
        try (PDDocument doc = Loader.loadPDF(content)) {
            if (doc.getNumberOfPages() > props.limits().maxPages()) throw new IOException("too many pages");
            VisibleText stripper = new VisibleText();
            List<String> pages = new ArrayList<>();
            int chars = 0, tried = 0, skipped = 0;
            boolean scanned = false;
            for (int p = 1; p <= doc.getNumberOfPages() && chars < props.limits().maxCharsPerDocument(); p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String t = limit(stripper.getText(doc));
                if (t.isBlank() && scans.available()) {
                    if (tried < props.limits().maxScannedPages()) {
                        tried++;
                        t = limit(scans.read(doc, p - 1));
                        scanned |= !t.isBlank();
                    } else {
                        skipped++;
                    }
                }
                chars += t.length();
                pages.add(t);
            }
            if (scanned) flags.add("the text was read from a scan; compare the values with the original");
            if (skipped > 0) flags.add(skipped + " pages without text were not read");
            if (stripper.hidden > 0) flags.add("hidden text was removed");
            return pages;
        }
    }

    private String limit(String s) {
        int max = props.limits().maxCharsPerDocument();
        return (s.length() > max ? s.substring(0, max) : s).replace("\r\n", "\n").replace("\0", "");
    }

    /** In a reply, the quoted earlier email is not new information. */
    static String withoutQuotedText(String body) {
        StringBuilder out = new StringBuilder();
        for (String line : body.split("\\R")) {
            if (line.matches("(?i)\\s*(on .{5,120} wrote:|-{2,}\\s*original message\\s*-{2,}).*")) break;
            if (!line.stripLeading().startsWith(">")) out.append(line).append('\n');
        }
        return out.toString();
    }

    private static boolean startsWith(byte[] b, String magic) {
        return b.length >= magic.length() && new String(b, 0, magic.length(), StandardCharsets.US_ASCII).equals(magic);
    }

    /** Leaves out text that a person cannot see: white, invisible or tiny. Attackers hide instructions there. */
    private static final class VisibleText extends PDFTextStripper {
        int hidden;

        VisibleText() throws IOException {
            setSortByPosition(true);
            addOperator(new SetNonStrokingColorSpace(this));
            addOperator(new SetNonStrokingColor(this));
            addOperator(new SetNonStrokingColorN(this));
            addOperator(new SetNonStrokingDeviceGrayColor(this));
            addOperator(new SetNonStrokingDeviceRGBColor(this));
            addOperator(new SetNonStrokingDeviceCMYKColor(this));
        }

        private float lastEnd = Float.NaN;

        /** Keeps the gap between two table columns as three spaces, so "label   value" stays readable. */
        @Override
        protected void writeString(String text, List<TextPosition> positions) throws IOException {
            if (!positions.isEmpty()) {
                TextPosition first = positions.getFirst(), last = positions.getLast();
                if (first.getXDirAdj() - lastEnd > 10) super.writeString("  ");
                lastEnd = last.getXDirAdj() + last.getWidthDirAdj();
            }
            super.writeString(text, positions);
        }

        @Override
        protected void writeLineSeparator() throws IOException {
            lastEnd = Float.NaN;
            super.writeLineSeparator();
        }

        @Override
        protected void processTextPosition(TextPosition t) {
            if (invisible(t)) {
                if (!t.getUnicode().isBlank()) hidden++;
            } else {
                super.processTextPosition(t);
            }
        }

        private boolean invisible(TextPosition t) {
            var state = getGraphicsState();
            if (state.getTextState().getRenderingMode() == RenderingMode.NEITHER || t.getFontSizeInPt() < 3) return true;
            try {
                int rgb = state.getNonStrokingColor().toRGB();
                return (rgb >> 16 & 255) > 245 && (rgb >> 8 & 255) > 245 && (rgb & 255) > 245;
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }
    }
}
