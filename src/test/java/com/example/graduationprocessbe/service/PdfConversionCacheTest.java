package com.example.graduationprocessbe.service;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import com.example.graduationprocessbe.repository.ThesisRepository;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class PdfConversionCacheTest {
 private byte[] docx(String content) throws Exception {
  var out=new ByteArrayOutputStream();
  try(var zip=new ZipOutputStream(out)) { zip.putNextEntry(new ZipEntry("word/document.xml"));zip.write(content.getBytes(StandardCharsets.UTF_8));zip.closeEntry(); }
  return out.toByteArray();
 }
 @Test void returnsSavedPdfWithoutConvertingAgain() throws Exception {
  var jdbc=mock(JdbcTemplate.class);
  byte[] source=docx("first revision"), pdf="%PDF-saved".getBytes(StandardCharsets.UTF_8);
  String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source));
  when(jdbc.query(eq("SELECT pdf FROM document_pdf_cache WHERE source_hash=?"), org.mockito.ArgumentMatchers.<RowMapper<byte[]>>any(),eq(hash))).thenReturn(List.of(pdf));
  var service=new PdfTemplateService(mock(ThesisRepository.class),mock(ThesisProcessService.class),jdbc);
  assertArrayEquals(pdf,service.convertDocxToPdf(source));
  verify(jdbc,never()).update(anyString(),org.mockito.ArgumentMatchers.<Object[]>any());
 }
 @Test void rejectsInvalidDocumentBeforeCacheLookup() {
  var jdbc=mock(JdbcTemplate.class);
  var service=new PdfTemplateService(mock(ThesisRepository.class),mock(ThesisProcessService.class),jdbc);
  assertThrows(IllegalArgumentException.class,()->service.convertDocxToPdf(new byte[0]));
  verifyNoInteractions(jdbc);
 }
 @Test void changedSourceUsesDifferentCacheEntry() throws Exception {
  var jdbc=mock(JdbcTemplate.class);
  byte[] a=docx("before correction"),b=docx("after correction");
  String keyA=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(a));
  String keyB=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
  byte[] pdfA="%PDF-first".getBytes(),pdfB="%PDF-second".getBytes();
  when(jdbc.query(anyString(),org.mockito.ArgumentMatchers.<RowMapper<byte[]>>any(),eq(keyA))).thenReturn(List.of(pdfA));
  when(jdbc.query(anyString(),org.mockito.ArgumentMatchers.<RowMapper<byte[]>>any(),eq(keyB))).thenReturn(List.of(pdfB));
  var service=new PdfTemplateService(mock(ThesisRepository.class),mock(ThesisProcessService.class),jdbc);
  assertArrayEquals(pdfA,service.convertDocxToPdf(a));
  assertArrayEquals(pdfB,service.convertDocxToPdf(b));
 }
}
