package com.family.finance.backup;

import com.family.finance.auth.LedgerWriteGate;
import com.family.finance.service.member.MemberDirectory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@Service
public class BackupFiles {
    public record Policy(boolean enabled, String cycle, String days, String times, String zone, int retention, Instant changedAt) {
        BackupSchedule schedule() { return BackupSchedule.parse(cycle, days, times, zone); }
    }
    public record Run(String id, String kind, String state, Instant completed, String digest, String note) {}
    public record Preview(String id, Instant expires, String fileHash, String targetHash, BackupArchive.Manifest manifest) {}

    private final JdbcTemplate jdbc;
    private final BackupArchive archive;
    private final LedgerWriteGate gate;
    private final MemberDirectory members;
    private final Path dir;

    public BackupFiles(JdbcTemplate jdbc, BackupArchive archive, LedgerWriteGate gate, MemberDirectory members,
                       @Value("${household.backup-dir}") String location) {
        this.jdbc = jdbc;
        this.archive = archive;
        this.gate = gate;
        this.members = members;
        this.dir = Path.of(location).toAbsolutePath().normalize();
    }

    public Policy policy() {
        return jdbc.queryForObject("SELECT enabled,cycle,days,clock_times,zone_id,retention,changed_at FROM backup_policy WHERE id=1",
                (rs, row) -> new Policy(rs.getBoolean(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getInt(6), rs.getTimestamp(7).toInstant()));
    }

    public String next() {
        var p = policy();
        return p.enabled() ? p.schedule().next(Instant.now()).atZone(ZoneId.of(p.zone())).toString() : "未启用";
    }

    public void update(boolean enabled, String cycle, String days, String times, String zone, int retention) {
        var rule = BackupSchedule.parse(cycle, days, times, zone);
        if (retention < 1 || retention > 1000) throw new IllegalArgumentException("保留份数须为 1 至 1000");
        String selected = String.join(",", rule.days().stream().sorted().map(String::valueOf).toList());
        String clocks = String.join(",", rule.times().stream().sorted().map(LocalTime::toString).toList());
        jdbc.update("UPDATE backup_policy SET enabled=?,cycle=?,days=?,clock_times=?,zone_id=?,retention=?,changed_at=CURRENT_TIMESTAMP(3) WHERE id=1",
                enabled, cycle, selected, clocks, zone, retention);
    }

    public List<Run> runs() {
        return jdbc.query("""
                SELECT id,action_kind,state,completed_at,digest,note FROM backup_run
                ORDER BY completed_at DESC, id DESC LIMIT 100
                """, (rs, row) -> new Run(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant(), rs.getString(5), rs.getString(6)));
    }

    public void manual() {
        if (!generate("MANUAL", null, null)) throw new IllegalArgumentException("备份生成失败，请查看执行记录");
        retention();
    }

    public void beforeLoanDeletion() {
        String id = UUID.randomUUID().toString();
        if (!generate("PRE_DELETE", null, null, id)) {
            throw new IllegalArgumentException("删除前备份失败，账户已保留。请到备份与恢复查看执行记录。");
        }
        // Verify the file on disk before rotating any earlier backups.
        archive.inspect(download(id));
        retention();
        if (!Files.isRegularFile(path(id, ".zip"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("未能保留删除前备份，账户已保留。");
        }
    }

    private boolean generate(String kind, Instant slot, String note) {
        return generate(kind, slot, note, UUID.randomUUID().toString());
    }

    private boolean generate(String kind, Instant slot, String note, String id) {
        if (!claim(id, kind, slot, "RUNNING", note)) return false;
        Path scratch = path(id, ".tmp");
        boolean finalized = false;
        try {
            Files.createDirectories(dir);
            byte[] file = archive.create();
            archive.inspect(file);
            Files.write(scratch, file, StandardOpenOption.CREATE_NEW);
            Files.move(scratch, path(id, ".zip"), StandardCopyOption.ATOMIC_MOVE);
            finalized = true;
            finish(id, "SUCCESS", BackupArchive.hash(file), note);
            return true;
        } catch (RuntimeException | IOException ex) {
            deleteScratch(scratch);
            finish(id, "FAILED", null, ex instanceof IOException ? "写入备份文件失败" : "账本快照或校验失败");
            if (finalized) deleteScratch(path(id, ".zip"));
            return false;
        }
    }

    private void retention() {
        int keep = policy().retention();
        var eligible = jdbc.queryForList("""
                SELECT id FROM backup_run WHERE state='SUCCESS' AND action_kind IN ('MANUAL','AUTO','PRE_RESTORE','PRE_DELETE')
                ORDER BY completed_at DESC,id DESC
                """, String.class);
        int retained = 0;
        for (var id : eligible) {
            Path file = path(id, ".zip");
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                jdbc.update("UPDATE backup_run SET state='FAILED',note='登记的备份文件已不存在' WHERE id=?", id);
                continue;
            }
            if (retained++ < keep) continue;
            try {
                Files.deleteIfExists(file);
                jdbc.update("UPDATE backup_run SET state='CLEANED',note='超过保留份数，文件已清理' WHERE id=?", id);
            } catch (IOException ex) {
                jdbc.update("UPDATE backup_run SET note='文件清理失败，下次重试' WHERE id=?", id);
            }
        }
    }

    public byte[] download(String id) {
        gate.readLock();
        try {
            var expected = jdbc.query("SELECT digest FROM backup_run WHERE id=? AND state='SUCCESS' AND digest IS NOT NULL",
                    (res, row) -> res.getString(1), id).stream().findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("备份文件不可下载"));
            var bytes = read(path(id, ".zip"));
            if (!BackupArchive.hash(bytes).equals(expected)) throw new IllegalArgumentException("备份文件校验失败");
            return bytes;
        } finally {
            gate.readUnlock();
        }
    }

    public Preview preview(byte[] bytes) {
        var snapshot = archive.inspect(bytes);
        String id = UUID.randomUUID().toString();
        try {
            Files.createDirectories(dir);
            Files.write(path(id, ".pending"), bytes, StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new IllegalArgumentException("无法保存待恢复文件");
        }
        return new Preview(id, Instant.now().plus(Duration.ofMinutes(15)), BackupArchive.hash(bytes),
                archive.fingerprint(), snapshot.manifest());
    }

    public void discard(Preview preview) {
        if (preview != null) deleteScratch(path(preview.id(), ".pending"));
    }

    public void restore(Preview preview, String newPassword) {
        if (preview == null || Instant.now().isAfter(preview.expires())) throw new IllegalArgumentException("预览已过期，请重新上传");
        if (!archive.fingerprint().equals(preview.targetHash())) throw new IllegalArgumentException("目标账本已有变化，请重新预览");
        var bytes = read(path(preview.id(), ".pending"));
        if (!BackupArchive.hash(bytes).equals(preview.fileHash())) throw new IllegalArgumentException("预览文件已变化");
        var snapshot = archive.inspect(bytes);
        String hash = members.encode(newPassword);
        if (members.initialized() && !generate("PRE_RESTORE", null, null))
            throw new IllegalArgumentException("恢复前备份失败，原账本未改变");
        try {
            archive.replace(snapshot, hash);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("恢复失败，目标环境账本已保留");
        }
        discard(preview);
        try { retention(); }
        catch (RuntimeException ignored) {
            // The restoration is committed. The periodic job can retry cleanup.
        }
    }

    public boolean currentAdminPassword(String username, String password) {
        var member = members.signedMember(username);
        return member != null && "ADMIN".equals(member.getRoleLabel()) && members.currentPassword(member, password);
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 10_000)
    void poll() {
        gate.lock();
        try {
            var now = Instant.now();
            clearExpiredPreview(now);
            if (!members.initialized()) return;
            var p = policy();
            if (p.enabled()) {
                Instant oldest = now.minus(Duration.ofHours(24));
                if (p.changedAt().isAfter(oldest)) oldest = p.changedAt();
                var slots = p.schedule().between(oldest, now);
                for (int i = 0; i + 1 < slots.size(); i++) {
                    claim(UUID.randomUUID().toString(), "AUTO", slots.get(i), "MISSED", "停止期间错过");
                }
                if (!slots.isEmpty()) {
                    Instant slot = slots.getLast();
                    String note = slot.plusSeconds(90).isBefore(now) ? "重启后补跑" : null;
                    if (generate("AUTO", slot, note)) retention();
                }
            }
            var cleaning = BackupSchedule.parse("DAILY", "", "03:00", p.zone())
                    .between(now.minus(Duration.ofHours(26)), now);
            if (!cleaning.isEmpty()) {
                var id = UUID.randomUUID().toString();
                if (claim(id, "CLEANUP", cleaning.getLast(), "RUNNING", null)) {
                    retention();
                    finish(id, "SUCCESS", null, "已检查保留份数");
                }
            }
        } finally {
            gate.unlock();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void recoverInterrupted() {
        gate.lock();
        try {
            var interrupted = jdbc.queryForList("SELECT id FROM backup_run WHERE state='RUNNING'", String.class);
            for (String id : interrupted) {
                deleteScratch(path(id, ".tmp"));
                deleteScratch(path(id, ".zip"));
                finish(id, "FAILED", null, "上次任务因应用重启中断");
            }
        } finally {
            gate.unlock();
        }
    }

    private void clearExpiredPreview(Instant now) {
        if (!Files.isDirectory(dir)) return;
        try (var paths = Files.newDirectoryStream(dir, "*.pending")) {
            for (var file : paths) {
                try {
                    if (file.getFileName().toString().matches("[0-9a-f-]{36}\\.pending")
                            && Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().plusSeconds(900).isBefore(now))
                        deleteScratch(file);
                } catch (IOException ignored) { }
            }
        } catch (IOException ignored) { }
    }

    private boolean claim(String id, String kind, Instant slot, String state, String note) {
        return jdbc.update("""
                INSERT IGNORE INTO backup_run(id,action_kind,slot_at,completed_at,state,note)
                VALUES (?,?,?,CURRENT_TIMESTAMP(3),?,?)
                """, id, kind, slot == null ? null : Timestamp.from(slot), state, note) == 1;
    }

    private void finish(String id, String state, String digest, String note) {
        jdbc.update("UPDATE backup_run SET completed_at=CURRENT_TIMESTAMP(3),state=?,digest=?,note=? WHERE id=?",
                state, digest, note, id);
    }

    private Path path(String id, String ext) {
        try {
            if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException();
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("无效的备份编号");
        }
        return dir.resolve(id + ext);
    }

    private static byte[] read(Path file) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > BackupArchive.MAX_BYTES)
                throw new IOException("file");
            return Files.readAllBytes(file);
        } catch (IOException ex) {
            throw new IllegalArgumentException("无法读取备份文件");
        }
    }

    private static void deleteScratch(Path scratch) {
        try { Files.deleteIfExists(scratch); }
        catch (IOException ignored) { }
    }
}
