package com.consultai.consult;

import com.consultai.auth.AuthenticatedUser;
import com.consultai.common.AppException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ConversationSearchController {
    static final int PAGE_SIZE = 20;
    public record Page(List<ConversationSearchRepository.Hit> items, boolean hasMore) {}
    private final ConversationSearchRepository repository;

    public ConversationSearchController(ConversationSearchRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/api/conversations/search")
    public Page search(@AuthenticationPrincipal AuthenticatedUser user,
                       @RequestParam UUID projectId, @RequestParam String q,
                       @RequestParam(required = false) OffsetDateTime before,
                       @RequestParam(required = false) UUID beforeId) {
        String keyword = q.strip();
        if (keyword.isEmpty()) return new Page(List.of(), false);
        if (keyword.length() > 200 || keyword.indexOf('\0') >= 0 || (before == null) != (beforeId == null)) {
            throw AppException.badRequest("INVALID_SEARCH", "搜索词或分页参数无效");
        }
        var hits = repository.find(user.id(), user.role(), projectId, keyword, before, beforeId, PAGE_SIZE + 1);
        boolean hasMore = hits.size() > PAGE_SIZE;
        return new Page(hasMore ? hits.subList(0, PAGE_SIZE) : hits, hasMore);
    }
}
