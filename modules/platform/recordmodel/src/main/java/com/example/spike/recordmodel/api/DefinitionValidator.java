package com.example.spike.recordmodel.api;

import java.util.List;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;

/**
 * Validator định nghĩa + phân loại tương thích. Trần cứng
 * (≤100 trường, ≤8 indexed không promotion, ≤2 searchable, trần slot
 * promotion mỗi kiểu) vượt là lỗi publish nêu con số — ngân sách chỉ
 * mục ép được trong sản phẩm, không phải hằng số giấu trong code
 * (cổng E1/E6). Thay đổi không có trong bảng phân loại thì chặn
 * publish mặc định (fail-closed, cổng E5).
 */
public interface DefinitionValidator {

    List<DefinitionIssue> validate(RecordTypeDefinition definition,
                                   DataDictionaryDefinition dictionary);

    CompatibilityReport compatibility(RecordTypeDefinition next,
                                      RecordTypeDefinition previousPublished,
                                      long instanceCount);
}
