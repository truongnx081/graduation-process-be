package com.example.graduationprocessbe.service;

import org.apache.poi.xwpf.usermodel.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.util.Locale;
import java.util.regex.Pattern;

/** Deliberately supports email formatting, not Word page layout or embedded objects. */
@Service
public class EmailWordService {
    public record Imported(String body, String fileName) {}

    public Imported read(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() == null ? "template.docx" : file.getOriginalFilename().replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        if (name.length() > 255) throw new IllegalArgumentException("Tên file tối đa 255 ký tự");
        if (!name.toLowerCase(Locale.ROOT).endsWith(".docx") || file.isEmpty() || file.getSize() > 5 * 1024 * 1024)
            throw new IllegalArgumentException("Chọn tệp .docx không trống, tối đa 5MB");
        try (XWPFDocument doc = new XWPFDocument(file.getInputStream())) {
            String body = elements(doc.getBodyElements());
            // Word may split a placeholder into differently formatted runs.
            body = Pattern.compile("\\{(?:<[^>]*>)*\\{.*?}(?:<[^>]*>)*}", Pattern.DOTALL).matcher(body)
                    .replaceAll(match -> java.util.regex.Matcher.quoteReplacement(match.group().replaceAll("<[^>]*>", "")));
            if (Jsoup.parse(body).text().isBlank()) throw new IllegalArgumentException("File Word chưa có nội dung email");
            if (body.length() > 200_000) throw new IllegalArgumentException("Nội dung email quá dài (tối đa 200.000 ký tự)");
            NotificationService.validate(Jsoup.parse(body).text(), "Nội dung Word");
            String text = Jsoup.parse(body).text().replaceAll("\\{\\{\\s*\\w+\\s*}}", "");
            if (text.contains("{{") || text.contains("}}")) throw new IllegalArgumentException("Biến trong Word bị thiếu hoặc sai dấu {{tenBien}}");
            return new Imported(WorkflowMailService.renderMessage(body), name);
        } catch (IllegalArgumentException ex) { throw ex; }
        catch (Exception ex) { throw new IllegalArgumentException("Không đọc được file Word. Dùng .docx hợp lệ, không đặt mật khẩu.", ex); }
    }

    private String elements(java.util.List<IBodyElement> elements) {
        StringBuilder html = new StringBuilder();
        for (IBodyElement element : elements) {
            if (element instanceof XWPFParagraph p) {
                String tag = "Title".equals(p.getStyle()) ? "h2" : p.getStyle() != null && p.getStyle().matches("Heading[1-6]") ? "h" + p.getStyle().substring(7) : "p";
                boolean list = p.getNumID() != null;
                String listTag = "bullet".equals(p.getNumFmt()) ? "ul" : "ol";
                if (list) html.append('<').append(listTag).append("><li>");
                else html.append('<').append(tag).append('>');
                for (XWPFRun run : p.getRuns()) {
                    String value = WorkflowMailService.escape(run.text()).replace("\n", "<br>");
                    if (run.isBold()) value = "<strong>" + value + "</strong>";
                    if (run.isItalic()) value = "<em>" + value + "</em>";
                    if (run instanceof XWPFHyperlinkRun link && link.getHyperlink(p.getDocument()) != null) {
                        String url = link.getHyperlink(p.getDocument()).getURL();
                        if (url.matches("(?i)^(https?://|mailto:).*")) value = "<a href=\"" + WorkflowMailService.escape(url) + "\">" + value + "</a>";
                    }
                    html.append(value);
                }
                if (list) html.append("</li></").append(listTag).append('>');
                else html.append("</").append(tag).append('>');
            } else if (element instanceof XWPFTable table) {
                html.append("<table><tbody>");
                for (XWPFTableRow row : table.getRows()) {
                    html.append("<tr>");
                    for (XWPFTableCell cell : row.getTableCells()) {
                        var properties = cell.getCTTc().getTcPr();
                        int span = properties != null && properties.isSetGridSpan() ? properties.getGridSpan().getVal().intValue() : 1;
                        boolean merged = properties != null && properties.isSetVMerge();
                        if (merged && !"restart".equals(String.valueOf(properties.getVMerge().getVal()))) continue;
                        int rowspan = 1;
                        if (merged) {
                            int column = 0;
                            for (var prior : row.getTableCells()) {
                                if (prior == cell) break;
                                var prop = prior.getCTTc().getTcPr();
                                column += prop != null && prop.isSetGridSpan() ? prop.getGridSpan().getVal().intValue() : 1;
                            }
                            for (int n = table.getRows().indexOf(row) + 1; n < table.getRows().size(); n++) {
                                int position = 0; boolean continuation = false;
                                for (var next : table.getRow(n).getTableCells()) {
                                    var prop = next.getCTTc().getTcPr();
                                    if (position == column) {
                                        continuation = prop != null && prop.isSetVMerge() && !"restart".equals(String.valueOf(prop.getVMerge().getVal()));
                                        break;
                                    }
                                    position += prop != null && prop.isSetGridSpan() ? prop.getGridSpan().getVal().intValue() : 1;
                                }
                                if (!continuation) break;
                                rowspan++;
                            }
                        }
                        html.append("<td colspan=\"").append(span).append("\" rowspan=\"").append(rowspan).append("\">")
                                .append(elements(cell.getBodyElements())).append("</td>");
                    }
                    html.append("</tr>");
                }
                html.append("</tbody></table>");
            }
        }
        return html.toString().replace("</ol><ol>", "").replace("</ul><ul>", "");
    }

    public byte[] export(String body) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (!WorkflowMailService.isRichText(body)) {
                for (String line : body.split("\\R", -1)) doc.createParagraph().createRun().setText(line);
                doc.write(out);
                return out.toByteArray();
            }
            for (Element block : Jsoup.parseBodyFragment(WorkflowMailService.renderMessage(body)).body().children()) {
                if (block.tagName().equals("table")) {
                    var rows = block.select("tr");
                    if (rows.isEmpty()) continue;
                    int cols = rows.stream().mapToInt(row -> row.children().size()).max().orElse(1);
                    XWPFTable table = doc.createTable(rows.size(), cols);
                    for (int i = 0; i < rows.size(); i++) for (int j = 0; j < rows.get(i).children().size(); j++)
                        table.getRow(i).getCell(j).setText(rows.get(i).child(j).text());
                } else if (block.tagName().equals("ul") || block.tagName().equals("ol")) {
                    int index = 1;
                    for (Element li : block.children()) doc.createParagraph().createRun().setText((block.tagName().equals("ol") ? index++ + ". " : "• ") + li.text());
                } else {
                    XWPFParagraph p = doc.createParagraph();
                    if (block.tagName().matches("h[1-6]")) p.setStyle("Heading" + block.tagName().substring(1));
                    writeRuns(p, block, false, false);
                }
            }
            doc.write(out);
            return out.toByteArray();
        }
    }

    private void writeRuns(XWPFParagraph p, org.jsoup.nodes.Node node, boolean bold, boolean italic) {
        if (node instanceof org.jsoup.nodes.TextNode text) {
            XWPFRun r = p.createRun(); r.setBold(bold); r.setItalic(italic); r.setText(text.getWholeText());
        } else if (node instanceof Element el) {
            if (el.tagName().equals("br")) { p.createRun().addBreak(); return; }
            for (var child : el.childNodes()) writeRuns(p, child, bold || el.tagName().matches("strong|b"), italic || el.tagName().matches("em|i"));
        }
    }
}
