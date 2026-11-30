package cn.raglex.community.notice;

import cn.raglex.community.shared.ApiError;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipInputStream;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.springframework.web.multipart.MultipartFile;

final class NoticeImport {
    private static final int MAX_FILE = 1024 * 1024;
    private static final int MAX_EXTRACTED = 5 * MAX_FILE;

    record Upload(String filename, byte[] content, String body) {}

    private NoticeImport() {}

    static Upload parse(MultipartFile upload) {
        String filename = upload == null ? null : upload.getOriginalFilename();
        if (filename == null || filename.isBlank()) throw NoticeRules.invalid("请选择要上传的 TXT 或 DOCX 文件");
        filename = filename.replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1);
        String lower = filename.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".txt") && !lower.endsWith(".docx")) {
            throw NoticeRules.invalid("只支持 TXT 和 DOCX 文件");
        }
        byte[] content;
        String body;
        try (var input = upload.getInputStream()) {
            content = input.readNBytes(MAX_FILE + 1);
            if (content.length == 0 || content.length > MAX_FILE) {
                throw NoticeRules.invalid("请上传 1 MB 以内的非空文件");
            }
            body = lower.endsWith(".txt") ? StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).toString()
                : docx(content);
        } catch (ApiError error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw NoticeRules.invalid("无法读取文件，请检查 DOCX 格式或将 TXT 另存为 UTF-8");
        }
        if (body.startsWith("\uFEFF")) body = body.substring(1);
        body = NoticeRules.strip(body);
        if (body.isEmpty() || body.indexOf('\0') >= 0) throw NoticeRules.invalid("文件没有可核对的文本");
        if (body.codePointCount(0, body.length()) > 16000) throw NoticeRules.invalid("正文超过 16000 字，请拆分通知");
        filename = filename.replaceAll("\\p{Cntrl}", "");
        if (!filename.matches(".*[\\p{L}\\p{N}].*")) filename = "通知附件";
        int limit = Math.min(180, filename.codePointCount(0, filename.length()));
        return new Upload(filename.substring(0, filename.offsetByCodePoints(0, limit)), content, body);
    }

    private static String docx(byte[] bytes) throws IOException {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            int entries = 0, total = 0;
            byte[] buffer = new byte[8192];
            while (zip.getNextEntry() != null) {
                if (++entries > 256) throw NoticeRules.invalid("DOCX 解压后体积超出限制");
                for (int count; (count = zip.read(buffer)) != -1;) {
                    total += count;
                    if (total > MAX_EXTRACTED) throw NoticeRules.invalid("DOCX 解压后体积超出限制");
                }
            }
        }
        List<String> lines = new ArrayList<>();
        try (var document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (var element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    if (!paragraph.getText().isBlank()) lines.add(paragraph.getText().strip());
                } else if (element instanceof XWPFTable table) {
                    for (var row : table.getRows()) {
                        var cells = row.getTableCells().stream().map(cell -> NoticeRules.strip(String.join(" ",
                            cell.getParagraphs().stream().map(p -> p.getText().replace("\n", " ")).toList()))).toList();
                        if (cells.stream().anyMatch(text -> !text.isEmpty())) lines.add(String.join(" | ", cells));
                    }
                }
            }
        }
        return String.join("\n", lines);
    }
}

