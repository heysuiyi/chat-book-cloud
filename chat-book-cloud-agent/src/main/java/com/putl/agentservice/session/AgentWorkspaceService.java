package com.putl.agentservice.session;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.AgentWorkspaceMapper;
import com.putl.agentservice.mapper.AgentWorkspaceMapper.Workspace;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.WorkspaceArticleItem;
import com.putl.articleservice.api.dto.WorkspaceArticlePage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.HashSet;
import java.util.List;

import static com.putl.agentservice.session.SessionOwner.currentUserId;

@Service
@RequiredArgsConstructor
public class AgentWorkspaceService {
    private final AgentWorkspaceMapper workspaces;
    private final AgentSessionMapper sessions;
    private final ArticleClient articles;

    public record WorkspacePage(List<Workspace> list, long total) {}
    public record ArticlePage(List<WorkspaceArticleItem> list, long total, List<Integer> linkedIds) {}

    public WorkspacePage page(int pageNo, int pageSize, String keyword) {
        var page = workspaces.page(new Page<>(Math.max(1, pageNo), Math.max(1, Math.min(pageSize, 50))),
                currentUserId(), StringUtils.hasText(keyword) ? keyword.strip() : null);
        return new WorkspacePage(page.getRecords(), page.getTotal());
    }

    public Workspace requireOwned(Integer id) {
        var workspace = id == null || id <= 0 ? null : workspaces.find(currentUserId(), id);
        if (workspace == null) throw new IllegalArgumentException("工作区不存在或无权访问");
        return workspace;
    }

    private String name(String title) {
        String value = title == null ? "" : title.strip();
        if (value.isEmpty() || value.length() > 48) throw new IllegalArgumentException("请输入 1 至 48 个字符的工作区名称");
        return value;
    }

    public Workspace create(String title) {
        var row = new AgentWorkspaceMapper.NewWorkspace(currentUserId(), name(title));
        if (workspaces.create(row) != 1 || row.getId() == null) throw new IllegalStateException("工作区创建失败");
        return new Workspace(row.getId(), row.getTitle());
    }

    public Workspace rename(Integer id, String title) {
        String value = name(title);
        if (id == null || workspaces.rename(currentUserId(), id, value) != 1) {
            throw new IllegalArgumentException("工作区不存在或无权访问");
        }
        return new Workspace(id, value);
    }

    public void delete(int id) {
        // 外键只移除工作区引用，会话、文章和审批记录都保留。
        if (workspaces.delete(currentUserId(), id) != 1) throw new IllegalArgumentException("工作区不存在或无权访问");
    }

    public void move(Integer sessionId, Integer workspaceId) {
        if (workspaceId != null) requireOwned(workspaceId);
        if (sessionId == null || sessions.move(sessionId, currentUserId(), workspaceId) != 1) {
            throw new IllegalArgumentException("对话不存在或无权访问");
        }
    }

    // 仅在打开文章选择器时访问文章服务，读文章标题不会影响会话列表。
    public ArticlePage articles(Integer id, boolean linkedOnly, int pageNo, int pageSize, String keyword) {
        List<Integer> links = id == null ? List.of() : workspaces.articles(requireOwned(id).id());
        if (linkedOnly && links.isEmpty()) return new ArticlePage(List.of(), 0, List.of());
        var page = queryArticles(Math.max(1, pageNo), Math.max(1, Math.min(pageSize, 50)),
                StringUtils.hasText(keyword) ? keyword.strip() : null, linkedOnly ? links : List.of());
        var ids = new HashSet<>(links);
        var linked = page.list().stream().map(WorkspaceArticleItem::articleId).filter(ids::contains).toList();
        if (linkedOnly && (linked.size() != page.list().size() || page.total() > ids.size())) {
            throw new IllegalStateException("文章列表与工作区关联不一致，请刷新后重试");
        }
        return new ArticlePage(page.list(), page.total(), linked);
    }

    public void setArticle(Integer workspaceId, Integer articleId, boolean linked) {
        int id = requireOwned(workspaceId).id();
        if (articleId == null || articleId <= 0) throw new IllegalArgumentException("请选择文章");
        if (!linked) {
            workspaces.unlink(id, articleId);
            return;
        }
        var page = queryArticles(1, 1, null, List.of(articleId));
        if (page.list().stream().noneMatch(item -> articleId.equals(item.articleId()))) {
            throw new IllegalArgumentException("文章不存在或无权访问");
        }
        workspaces.link(id, articleId);
    }

    private WorkspaceArticlePage queryArticles(int pageNo, int pageSize, String keyword, List<Integer> articleIds) {
        var result = articles.pageWorkspaceArticles(currentUserId(), pageNo, pageSize, keyword, articleIds);
        if (result == null || !result.isSuccess() || result.getData() == null) {
            throw new IllegalStateException("暂时无法读取文章");
        }
        return result.getData();
    }
}
