package com.example.spike.recordstore.domain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Cursor keyset mờ cho client: danh sách giá trị sắp xếp của dòng
 * cuối trang trước + id, mã hoá Base64URL, phân tách bằng ký tự
 * điều khiển không xuất hiện trong giá trị đã chuẩn hoá. Giá trị
 * null mã hoá bằng dấu riêng. Cursor hỏng/sai số khoá = lỗi 400 rõ,
 * không âm thầm quay về trang đầu.
 */
public final class CursorCodec {

    private static final String SEP = "\u0001";
    private static final String NULL_MARK = "\u0000";

    private CursorCodec() {
    }

    public static String encode(List<String> sortValues, String id) {
        List<String> parts = new ArrayList<>();
        for (String value : sortValues) {
            parts.add(value == null ? NULL_MARK : value);
        }
        parts.add(id);
        String joined = String.join(SEP, parts);
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(joined.getBytes(StandardCharsets.UTF_8));
    }

    /** Trả về sortValues + id ở phần tử cuối; {@code expectedKeys} khoá sắp. */
    public static List<String> decode(String cursor, int expectedKeys) {
        try {
            String joined = new String(
                    Base64.getUrlDecoder().decode(cursor),
                    StandardCharsets.UTF_8);
            String[] parts = joined.split(SEP, -1);
            if (parts.length != expectedKeys + 1) {
                throw new IllegalArgumentException("sai số khoá");
            }
            List<String> out = new ArrayList<>();
            for (String part : parts) {
                out.add(NULL_MARK.equals(part) ? null : part);
            }
            return out;
        } catch (IllegalArgumentException e) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Cursor phân trang không hợp lệ, nạp lại trang đầu");
        }
    }
}
