package com.family.finance.web.lite;

import com.family.finance.auth.MemberPrincipal;
import com.family.finance.repository.LiteInventoryMapper;
import com.family.finance.service.lite.LiteInventoryService;
import com.family.finance.service.lite.LiteMonths;
import com.family.finance.service.lite.LiteLoanService;
import com.family.finance.service.lite.LoanDeletionService;
import com.family.finance.service.member.MemberDirectory;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.YearMonth;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.Map;
import java.util.stream.Collectors;

@Controller
@RequiredArgsConstructor
public class HouseholdSettingsController {
    private final MemberDirectory members;
    private final LiteInventoryService inventory;
    private final LiteMonths months;
    private final LiteLoanService loans;
    private final LoanDeletionService deletion;
    @Value("${household.setup-token}") private String setupToken;

    @GetMapping("/")
    String home() { return "redirect:/overview"; }

    @GetMapping("/login")
    String login(@AuthenticationPrincipal MemberPrincipal me) {
        if (!members.initialized()) return "redirect:/setup";
        return me == null ? "lite/login" : "redirect:/overview";
    }

    @GetMapping("/setup")
    String setup() { return members.initialized() ? "redirect:/login" : "lite/setup"; }

    @PostMapping("/setup")
    String setup(@RequestParam String token, @RequestParam String family, @RequestParam String username,
                 @RequestParam String name, @RequestParam String password, RedirectAttributes redirect) {
        if (members.initialized()) return "redirect:/login";
        if (!MemberDirectory.tokenMatches(setupToken, token)) {
            redirect.addFlashAttribute("problem", "部署设置口令不正确。请从本机配置重新复制，再填写表单。");
            return "redirect:/setup";
        }
        try {
            members.setup(family, username, name, password);
            return "redirect:/login";
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
            return "redirect:/setup";
        }
    }

    @GetMapping("/settings/family")
    String family(@AuthenticationPrincipal MemberPrincipal me, Model model) {
        model.addAttribute("title", "家庭管理");
        model.addAttribute("section", "family");
        model.addAttribute("members", members.listAll(me.getFamilyId()));
        return "lite/family";
    }

    @PostMapping("/settings/family/add")
    String add(@RequestParam String month, @RequestParam String username, @RequestParam String name,
               @RequestParam String password, RedirectAttributes redirect) {
        return save("/settings/family", month, redirect, () -> members.add(username, name, password));
    }

    @PostMapping("/settings/family/reset")
    String reset(@RequestParam String month, @RequestParam long id, @RequestParam String password,
                 RedirectAttributes redirect) {
        return save("/settings/family", month, redirect, () -> members.reset(id, password));
    }

    @PostMapping("/settings/family/status")
    String status(@RequestParam String month, @RequestParam long id, @RequestParam boolean archived,
                  RedirectAttributes redirect) {
        return save("/settings/family", month, redirect, () -> members.setArchived(id, archived));
    }

    @GetMapping("/profile/password")
    String passwordPage(Model model) {
        model.addAttribute("title", "修改密码");
        return "lite/password";
    }

    @PostMapping("/profile/password")
    String password(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String current,
                    @RequestParam String password, HttpServletRequest request, RedirectAttributes redirect) {
        try {
            members.changePassword(me.getMemberId(), current, password);
            if (request.getSession(false) != null) request.getSession(false).invalidate();
            return "redirect:/login";
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
            return "redirect:/profile/password";
        }
    }

    @GetMapping("/settings/accounts")
    String accounts(@AuthenticationPrincipal MemberPrincipal me, Model model) {
        var month = (YearMonth) model.asMap().get("month");
        model.addAttribute("title", "账户管理");
        model.addAttribute("section", "accounts");
        model.addAttribute("state", months.view(me.getFamilyId(), month));
        model.addAttribute("accounts", inventory.accounts(me.getFamilyId(), month));
        model.addAttribute("members", members.listAll(me.getFamilyId()));
        model.addAttribute("names", members.nameMap(me.getFamilyId()));
        model.addAttribute("loanDeletions", deletion.previews(me.getFamilyId()));
        model.addAttribute("loanBalances", loans.balances(me.getFamilyId(), month));
        model.addAttribute("loanHistory", loans.history(me.getFamilyId()).stream()
                .collect(Collectors.groupingBy(com.family.finance.repository.LiteLoanMapper.Payment::accountId)));
        model.addAttribute("loanToday", LocalDate.now(LiteMonths.ZONE));
        model.addAttribute("kinds", LiteInventoryService.Kind.values());
        var kinds = new java.util.LinkedHashMap<String,String>();
        for (var kind : LiteInventoryService.Kind.values()) kinds.put(kind.name(), kind.label());
        model.addAttribute("kindNames", Map.copyOf(kinds));
        return "lite/accounts";
    }

    @PostMapping("/settings/accounts/save")
    String saveAccount(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                       @RequestParam long revision, @RequestParam(required = false) Long id,
                       @RequestParam(required = false) BigDecimal loanOpening,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate loanOpenedOn,
                       @RequestParam(required = false) String cashRule,
                       @ModelAttribute LiteInventoryMapper.Form form, RedirectAttributes redirect) {
        return save("/settings/accounts", month, redirect,
                () -> inventory.saveAccount(me.getFamilyId(), 0, YearMonth.parse(month), revision, id, form, loanOpening, loanOpenedOn, cashRule));
    }

    @PostMapping("/settings/accounts/deactivate")
    String deactivate(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                      @RequestParam long revision, @RequestParam long id, RedirectAttributes redirect) {
        return save("/settings/accounts", month, redirect,
                () -> inventory.deactivate(me.getFamilyId(), 0, YearMonth.parse(month), revision, id));
    }

    @PostMapping("/settings/accounts/resume")
    String resume(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                  @RequestParam long revision, @RequestParam long id, @RequestParam String fingerprint,
                  RedirectAttributes redirect) {
        if (!me.isAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return save("/settings/accounts", month, redirect,
                () -> inventory.resume(me.getFamilyId(), YearMonth.parse(month), revision, id, fingerprint));
    }

    @PostMapping("/settings/accounts/delete")
    String deleteAccount(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                         @RequestParam long revision, @RequestParam long id, @RequestParam String fingerprint,
                         RedirectAttributes redirect) {
        if (!me.isAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return save("/settings/accounts", month, redirect,
                () -> deletion.delete(me.getFamilyId(), YearMonth.parse(month), revision, id, fingerprint, false));
    }

    @PostMapping("/settings/accounts/delete-loan")
    String deleteLoan(@AuthenticationPrincipal MemberPrincipal me, @RequestParam String month,
                      @RequestParam long revision, @RequestParam long id, @RequestParam String fingerprint,
                      RedirectAttributes redirect) {
        if (!me.isAdmin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return save("/settings/accounts", month, redirect,
                () -> deletion.delete(me.getFamilyId(), YearMonth.parse(month), revision, id, fingerprint));
    }

    @GetMapping("/health")
    @ResponseBody
    Map<String, Object> health(Model model) {
        return Map.of("status", "UP", "version", model.asMap().get("version"));
    }

    static String save(String path, String month, RedirectAttributes redirect, Runnable operation) {
        try {
            operation.run();
            redirect.addFlashAttribute("success", "已保存");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode() != HttpStatus.CONFLICT) throw ex;
            redirect.addFlashAttribute("problem", ex.getReason());
        }
        redirect.addAttribute("month", month);
        return "redirect:" + path;
    }
}
