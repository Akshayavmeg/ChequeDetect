-- Synthetic dev/test data only. Never real customer information.
-- Applied only when the "dev" or "test" Spring profile adds this location to
-- spring.flyway.locations (see backend/src/main/resources/application-dev.yml).
-- All three users share the password: Massmutual@123 (BCrypt hash below).

INSERT INTO users (username, email, password_hash, role) VALUES
    ('admin.demo', 'admin.demo@massmutual.test', '$2a$10$vXYFfldvrgXFNNcqw70zvuanNXJXCrXJtDsrgvNGMIvLhf1wYyI3G', 'ADMIN'),
    ('operator.demo', 'operator.demo@massmutual.test', '$2a$10$vXYFfldvrgXFNNcqw70zvuanNXJXCrXJtDsrgvNGMIvLhf1wYyI3G', 'OPERATOR'),
    ('reviewer.demo', 'reviewer.demo@massmutual.test', '$2a$10$vXYFfldvrgXFNNcqw70zvuanNXJXCrXJtDsrgvNGMIvLhf1wYyI3G', 'REVIEWER');

INSERT INTO bank_accounts (account_number, routing_number, account_holder_name, account_type, balance, status, opened_date) VALUES
    ('SYN0000000001', '021000021', 'Jordan Rivera', 'CHECKING', 5230.18, 'ACTIVE', '2021-03-14'),
    ('SYN0000000002', '021000021', 'Casey Nguyen', 'CHECKING', 1120.00, 'ACTIVE', '2022-07-01'),
    ('SYN0000000003', '021000021', 'Morgan Lee', 'SAVINGS', 340.55, 'CLOSED', '2019-11-20');
