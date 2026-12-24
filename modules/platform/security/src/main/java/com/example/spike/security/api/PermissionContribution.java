package com.example.spike.security.api;

import java.util.List;

import com.example.spike.security.api.RbacModels.PermissionDef;

/**
 * Điểm đăng ký permission của một module: module khai báo bean
 * này với các permission {@code module:resource:action} của mình;
 * registry gom lại cùng catalog nền. Admin không tự chế chuỗi
 * permission ngoài registry — grant chỉ tham chiếu khoá đã đăng
 * ký hoặc mẫu {@code *} khớp khoá đã đăng ký.
 */
@FunctionalInterface
public interface PermissionContribution {

    List<PermissionDef> permissions();
}
