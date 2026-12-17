package com.family.finance.web.lite;

import com.family.finance.auth.MemberPrincipal;
import com.family.finance.backup.BackupFiles;
import com.family.finance.service.member.MemberDirectory;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;

@Controller
@RequiredArgsConstructor
public class BackupController {
    private static final String PREVIEW = "householdRestorePreview";
    private final BackupFiles files;
    private final MemberDirectory members;
    @Value("${household.setup-token}") private String setupToken;

    @GetMapping("/settings/backup")
    String settings(HttpSession session, Model model) {
        model.addAttribute("title", "备份与恢复");
        model.addAttribute("section", "backup");
        model.addAttribute("policy", files.policy());
        model.addAttribute("next", files.next());
        model.addAttribute("runs", files.runs());
        model.addAttribute("preview", session.getAttribute(PREVIEW));
        return "lite/backup";
    }

    @PostMapping("/settings/backup/policy")
    String policy(@RequestParam String month, @RequestParam(defaultValue = "false") boolean enabled,
                  @RequestParam String cycle, @RequestParam(defaultValue = "") String days,
                  @RequestParam String times, @RequestParam String zone, @RequestParam int retention,
                  RedirectAttributes redirect) {
        String target = HouseholdSettingsController.save("/settings/backup", month, redirect,
                () -> files.update(enabled, cycle, days, times, zone, retention));
        if (redirect.getFlashAttributes().containsKey("problem")) redirect.addFlashAttribute("openBackupPolicy", true);
        return target;
    }

    @PostMapping("/settings/backup/now")
    String now(@RequestParam String month, RedirectAttributes redirect) {
        return HouseholdSettingsController.save("/settings/backup", month, redirect, files::manual);
    }

    @GetMapping("/settings/backup/download/{id}")
    ResponseEntity<byte[]> download(@PathVariable String id) {
        try {
            var bytes = files.download(id);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_TYPE, "application/zip")
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename("household-" + id + ".zip").build().toString())
                    .body(bytes);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @PostMapping("/settings/backup/preview")
    String preview(@RequestParam String month, @RequestParam MultipartFile file,
                   HttpSession session, RedirectAttributes redirect) {
        redirect.addFlashAttribute("openBackupRestore", true);
        return HouseholdSettingsController.save("/settings/backup", month, redirect, () -> stage(file, session));
    }

    @PostMapping("/settings/backup/restore")
    String restore(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                   @RequestParam String currentPassword, @RequestParam String password,
                   @RequestParam String confirmation, HttpSession session, RedirectAttributes redirect) {
        if (!files.currentAdminPassword(me.getUsername(), currentPassword))
            return problem("/settings/backup", month, redirect, "当前管理员密码不正确");
        if (!"替换账本".equals(confirmation))
            return problem("/settings/backup", month, redirect, "请输入「替换账本」以确认");
        try {
            files.restore((BackupFiles.Preview) session.getAttribute(PREVIEW), password);
            session.invalidate();
            return "redirect:/login";
        } catch (IllegalArgumentException ex) {
            return problem("/settings/backup", month, redirect, ex.getMessage());
        }
    }

    @GetMapping("/setup/restore")
    String setupRestore(HttpSession session, Model model) {
        if (members.initialized()) return "redirect:/login";
        model.addAttribute("preview", session.getAttribute(PREVIEW));
        return "lite/setup-restore";
    }

    @PostMapping("/setup/restore/preview")
    String setupPreview(@RequestParam String token, @RequestParam MultipartFile file,
                        HttpSession session, RedirectAttributes redirect) {
        requireSetup(token);
        try { stage(file, session); }
        catch (IllegalArgumentException ex) { redirect.addFlashAttribute("problem", ex.getMessage()); }
        return "redirect:/setup/restore";
    }

    @PostMapping("/setup/restore/apply")
    String setupApply(@RequestParam String token, @RequestParam String password, HttpSession session,
                      RedirectAttributes redirect) {
        requireSetup(token);
        try {
            files.restore((BackupFiles.Preview) session.getAttribute(PREVIEW), password);
            session.invalidate();
            return "redirect:/login";
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
            return "redirect:/setup/restore";
        }
    }

    private void requireSetup(String token) {
        if (members.initialized() || !MemberDirectory.tokenMatches(setupToken, token))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private void stage(MultipartFile file, HttpSession session) {
        try {
            // A rejected replacement must not leave an older upload ready to restore.
            var previous = (BackupFiles.Preview) session.getAttribute(PREVIEW);
            session.removeAttribute(PREVIEW);
            files.discard(previous);
            session.setAttribute(PREVIEW, files.preview(file.getBytes()));
        } catch (IOException ex) {
            throw new IllegalArgumentException("读取备份文件失败");
        }
    }

    private static String problem(String path, String month, RedirectAttributes redirect, String reason) {
        redirect.addFlashAttribute("problem", reason);
        redirect.addAttribute("month", month);
        return "redirect:" + path;
    }
}
