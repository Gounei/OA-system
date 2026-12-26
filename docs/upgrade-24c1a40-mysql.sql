-- 工作台常用应用，原有用户默认无收藏。
CREATE TABLE IF NOT EXISTS workspace_favorites (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    path VARCHAR(120) NOT NULL,
    UNIQUE KEY uk_favorite_owner_path (owner_id, path),
    CONSTRAINT fk_favorite_employee FOREIGN KEY (owner_id) REFERENCES employees(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
