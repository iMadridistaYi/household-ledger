package com.family.finance.web.lite;

import com.family.finance.auth.MemberPrincipal;
import com.family.finance.service.lite.LiteMonths;
import com.family.finance.service.member.MemberDirectory;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.info.BuildProperties;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.time.YearMonth;

@ControllerAdvice
@RequiredArgsConstructor
public class PageContext {
    private final BuildProperties build;
    private final MemberDirectory members;

    @ModelAttribute
    void pageContext(@AuthenticationPrincipal MemberPrincipal me, HttpServletRequest request, Model model) {
        var month = LiteMonths.current();
        String raw = request.getParameter("month");
        if (raw != null && raw.matches("[0-9]{4}-[0-9]{2}")) {
            try { month = LiteMonths.valid(YearMonth.parse(raw)); }
            catch (RuntimeException ignored) { }
        }
        model.addAttribute("month", month);
        model.addAttribute("currentMonth", LiteMonths.current());
        if (me != null) model.addAttribute("preference", me.getFamilyId() + ":" + me.getMemberId());
        model.addAttribute("version", build.getVersion());
        model.addAttribute("person", me == null ? "" : me.getDisplayName());
        model.addAttribute("isAdmin", me != null && me.isAdmin());
        model.addAttribute("familyName", me == null ? "家庭资产簿" : members.householdName());
        model.addAttribute("isSettings", request.getServletPath().startsWith("/settings/"));
    }
}
