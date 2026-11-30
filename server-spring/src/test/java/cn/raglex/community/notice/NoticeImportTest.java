package cn.raglex.community.notice;

import cn.raglex.community.shared.ApiError;
import java.io.ByteArrayOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;

class NoticeImportTest {
    @Test
    void preservesDocxBlockOrderAndTableParagraphBoundaries() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var docx = new XWPFDocument()) {
            docx.createParagraph().createRun().setText("登记安排");
            var row = docx.createTable(1, 2).getRow(0);
            row.getCell(0).setText("3号楼");
            row.getCell(1).setText("A厅");
            row.getCell(1).addParagraph().createRun().setText("请携带材料");
            docx.createParagraph().createRun().setText("现场咨询");
            docx.write(bytes);
        }
        var result = NoticeImport.parse(file("C:\\users\\办理.docx", bytes.toByteArray()));
        assertEquals("办理.docx", result.filename());
        assertEquals("登记安排\n3号楼 | A厅 请携带材料\n现场咨询", result.body());
    }

    @Test
    void rejectsInvalidTextMalformedDocxAndOversizedInflatedInput() throws Exception {
        assertThrows(ApiError.class, () -> NoticeImport.parse(null));
        assertThrows(ApiError.class, () -> NoticeImport.parse(file("坏编码.txt", new byte[]{(byte) 0x81})));
        assertThrows(ApiError.class, () -> NoticeImport.parse(file("坏压缩包.docx", new byte[]{1, 2, 3})));
        assertThrows(ApiError.class, () -> NoticeImport.parse(file("过大.txt", new byte[1024 * 1024 + 1])));
        var body = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(body)) {
            zip.putNextEntry(new ZipEntry("inflated"));
            byte[] zero = new byte[1024 * 1024];
            for (int i = 0; i < 6; i++) zip.write(zero);
        }
        var error = assertThrows(ApiError.class, () -> NoticeImport.parse(file("膨胀.docx", body.toByteArray())));
        assertTrue(error.getMessage().contains("解压后体积"));
    }

    private static MockMultipartFile file(String name, byte[] bytes) {
        return new MockMultipartFile("file", name, "application/octet-stream", bytes);
    }
}

