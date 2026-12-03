package com.dau.labmanagement.server.model.service.authorization;

/**
 * Features exposed by the authenticated Server application.
 */
public enum ServerFeature {

    ADMIN_DASHBOARD(
            "Tổng quan quản trị",
            "Tổng quan hệ thống và các lối tắt quản trị."),

    ACCOUNT_MANAGEMENT(
            "Quản lý tài khoản",
            "Tạo, khóa/mở khóa, đặt lại mật khẩu và xóa tài khoản."),

    RECORDING_ADMINISTRATION(
            "Quản lý bản ghi",
            "Quản lý file ghi hình và cấu hình thời hạn lưu."),

    TEACHER_DASHBOARD(
            "Dashboard phòng máy",
            "Lưới máy kèm trạng thái kết nối, RTT và mất gói."),

    LIVE_VIEW(
            "Giám sát màn hình",
            "Xem màn hình của máy sinh viên được chọn."),

    SCREEN_LOCK(
            "Khóa / Mở khóa",
            "Khóa hoặc mở khóa máy sinh viên."),

    LECTURE_BROADCAST(
            "Trình chiếu bài giảng",
            "Phát bài giảng tới các máy sinh viên."),

    FILE_DISTRIBUTION(
            "Gửi tài liệu",
            "Gửi tài liệu vào thư mục DeBai của sinh viên."),

    SUBMISSION_COLLECTION(
            "Thu bài",
            "Tạo đợt thu, chọn máy và theo dõi trạng thái nộp bài."),

    PERSONAL_RECORDINGS(
            "Bản ghi của tôi",
            "Các bản ghi do chính giảng viên này tạo.");

    private final String title;
    private final String description;

    ServerFeature(String title, String description) {
        this.title = title;
        this.description = description;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }
}