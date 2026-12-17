package com.family.finance.service.member;

import com.family.finance.domain.member.Member;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class MemberDirectory {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;

    public List<Member> listAll(long familyId) {
        return jdbc.query("SELECT id,family_id,username,display_name,role_label,archived_at,created_at "
                + "FROM member WHERE family_id=? ORDER BY id", new BeanPropertyRowMapper<>(Member.class), familyId);
    }

    public Map<Long,String> nameMap(long familyId) {
        var map = new LinkedHashMap<Long,String>();
        listAll(familyId).forEach(m -> map.put(m.getId(), m.getDisplayName()));
        return map;
    }

    public Member signedMember(String username) {
        return jdbc.query("SELECT * FROM member WHERE username=? AND archived_at IS NULL AND password_hash IS NOT NULL "
                        + "AND (password_expires_at IS NULL OR password_expires_at > CURRENT_TIMESTAMP(3))",
                new BeanPropertyRowMapper<>(Member.class), username.strip().toLowerCase(Locale.ROOT))
                .stream().findFirst().orElse(null);
    }

    public boolean initialized() {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM family WHERE id=1)", Boolean.class));
    }

    public boolean sessionValid(long id, String username, String passwordHash, String role) {
        var member = signedMember(username);
        return member != null && member.getId() == id && Objects.equals(member.getPasswordHash(), passwordHash)
                && Objects.equals(member.getRoleLabel(), role);
    }

    public String householdName() {
        return jdbc.query("SELECT name FROM family WHERE id=1", (rs, index) -> rs.getString(1))
                .stream().findFirst().orElse("家庭资产簿");
    }

    @Transactional
    public void setup(String familyName, String username, String displayName, String password) {
        if (initialized()) throw new IllegalArgumentException("家庭已经初始化");
        jdbc.update("INSERT INTO family(id,name) VALUES(1,?)", name(familyName));
        jdbc.update("INSERT INTO member(family_id,username,display_name,role_label,password_hash) VALUES(1,?,?,'ADMIN',?)",
                login(username), name(displayName), encode(password));
    }

    public void add(String username, String displayName, String password) {
        String login = login(username);
        if (exists(login)) throw new IllegalArgumentException("登录名已存在");
        jdbc.update("INSERT INTO member(family_id,username,display_name,role_label,password_hash,must_change_pw,password_expires_at) "
                        + "VALUES(1,?,?,'MEMBER',?,TRUE,CURRENT_TIMESTAMP(3)+INTERVAL 24 HOUR)",
                login, name(displayName), encode(password));
    }

    public void changePassword(long id, String current, String next) {
        var hash = jdbc.query("SELECT password_hash FROM member WHERE id=? AND archived_at IS NULL",
                (rs, row) -> rs.getString(1), id).stream().findFirst().orElse(null);
        if (hash == null || current == null || current.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(current, hash)) throw new IllegalArgumentException("当前密码不正确");
        jdbc.update("UPDATE member SET password_hash=?,must_change_pw=FALSE,password_expires_at=NULL WHERE id=?", encode(next), id);
    }

    public void reset(long id, String newPassword) {
        if (jdbc.update("UPDATE member SET password_hash=?,must_change_pw=TRUE,password_expires_at=CURRENT_TIMESTAMP(3)+INTERVAL 24 HOUR "
                        + "WHERE id=? AND family_id=1 AND archived_at IS NULL",
                encode(newPassword), id) != 1) throw new IllegalArgumentException("成员不存在或已停用");
    }

    @Transactional
    public void setArchived(long id, boolean archived) {
        Member member = listAll(1).stream().filter(m -> m.getId() == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("成员不存在"));
        if (archived && "ADMIN".equals(member.getRoleLabel())) {
            throw new IllegalArgumentException("须保留启用的管理者");
        }
        if (archived) {
            jdbc.update("UPDATE member SET archived_at=CURRENT_TIMESTAMP(3),password_hash=NULL,"
                    + "must_change_pw=FALSE,password_expires_at=NULL WHERE id=? AND family_id=1", id);
        } else {
            jdbc.update("UPDATE member SET archived_at=NULL WHERE id=? AND family_id=1", id);
        }
    }

    public String encode(String raw) {
        if (raw == null || raw.length() < 10 || raw.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("密码须至少 10 个字符，最多 72 字节");
        }
        return passwords.encode(raw);
    }

    public boolean currentPassword(Member member, String raw) {
        return member != null && raw != null && raw.getBytes(StandardCharsets.UTF_8).length <= 72
                && passwords.matches(raw, member.getPasswordHash());
    }

    public static boolean tokenMatches(String configured, String supplied) {
        if (configured == null || configured.length() < 16 || supplied == null) return false;
        return MessageDigest.isEqual(configured.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8));
    }

    private boolean exists(String login) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM member WHERE username=?)",
                Boolean.class, login));
    }

    static String login(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9_.-]{3,64}")) {
            throw new IllegalArgumentException("登录名须为 3 至 64 位英文字母、数字、点、横线或下划线");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    static String name(String value) {
        if (value == null || value.isBlank() || value.strip().length() > 80) {
            throw new IllegalArgumentException("请输入不超过 80 个字符的名称");
        }
        return value.strip();
    }
}
