package com.family.finance.web.lite;

import com.family.finance.auth.MemberPrincipal;
import com.family.finance.service.lite.LiteIncomeService;
import com.family.finance.service.lite.LiteIncomeService.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/income")
@RequiredArgsConstructor
class IncomeWriteController {
    private static final String KEY = "income.import.preview";
    private final LiteIncomeService income;
    private final ObjectMapper json;
    record Ticket(UUID token) {}

    private <T> T read(HttpServletRequest request, Class<T> type) {
        try {
            var bytes = request.getInputStream().readNBytes(16385);
            if (bytes.length > 16384) throw new IllegalArgumentException("数据过大，请每次只导入一人一年的收入");
            var result = json.readValue(bytes, type);
            if (result != null) return result;
        } catch (IOException ignored) {
            // Do not expose or log raw salary data on a parse error.
        }
        throw new IllegalArgumentException("收入格式有误，请重新核对");
    }

    @PostMapping(value = {"", "/bonus"}, consumes = "application/json")
    Map<String,Boolean> save(@AuthenticationPrincipal MemberPrincipal me, HttpServletRequest request) {
        income.save(me.getFamilyId(), me.getMemberId(), read(request, Edit.class),
                request.getServletPath().endsWith("/bonus"));
        return Map.of("saved", true);
    }

    @PostMapping(value = "/import/preview", consumes = "application/json")
    Map<String,Object> preview(@AuthenticationPrincipal MemberPrincipal me, HttpServletRequest request, HttpSession session) {
        var plan = income.preview(me.getFamilyId(), me.getMemberId(), read(request, Batch.class));
        session.setAttribute(KEY, plan);
        var rows = plan.lines().stream().map(r -> Map.of("item", r.item(), "paidMonth", r.paidMonth()==null ? "" : r.paidMonth().toString().substring(0,7), "overwrite", r.version() > 0,
                "gross", r.gross().toPlainString(), "net", r.net().toPlainString())).toList();
        return Map.of("token", plan.token(), "name", plan.name(), "year", plan.year(), "rows", rows);
    }

    @PostMapping(value = "/import/confirm", consumes = "application/json")
    Map<String,Boolean> confirm(@AuthenticationPrincipal MemberPrincipal me, HttpServletRequest request, HttpSession session) {
        income.confirm(me.getFamilyId(), me.getMemberId(), (Preview) session.getAttribute(KEY),
                read(request, Ticket.class).token());
        session.removeAttribute(KEY);
        return Map.of("saved", true);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(Map.of("problem", error.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> conflict(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("problem", error.getReason()));
    }
}
