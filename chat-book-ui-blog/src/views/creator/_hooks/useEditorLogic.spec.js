// @vitest-environment jsdom

import { h, reactive, ref } from 'vue';
import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
    getModerationRevisionBase, publishArticle, queryArticle, renameArticle, saveDraftArticle, submitModerationRevision,
    unpublishArticle
} from '@/views/article/_domain/article.js';
import { confirmAction, notify } from '@/utils/feedback.js';
import { saveDraft } from '@/utils/draftStorage.js';
import { useEditorLogic } from './useEditorLogic.js';

vi.mock('@/views/article/_domain/article.js', () => ({
    queryArticle: vi.fn(), publishArticle: vi.fn(), saveDraftArticle: vi.fn(), unpublishArticle: vi.fn(), renameArticle: vi.fn(),
    getModerationRevisionBase: vi.fn(), submitModerationRevision: vi.fn(), uploadFile: vi.fn()
}));
vi.mock('@/views/creator/_domain/agent.js', () => ({ extractArticleSummary: vi.fn() }));
vi.mock('@/views/article/_domain/tag.js', () => ({ getHotAuthorTags: vi.fn(), searchAuthorTags: vi.fn() }));
vi.mock('@/utils/feedback.js', () => ({
    confirmAction: vi.fn(), notify: { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
}));

const draft = {
    id: 42, status: 0, userId: 7, currentVersionNo: 5, updatedAt: '2020-08-01 09:20:00',
    title: '文章标题', abstractText: '文章摘要', content: '## 正文', contentFormat: 'MARKDOWN',
    authorTags: ['写作'], creationStatements: ['AI_ASSISTED']
};

describe('useEditorLogic', () => {
    let wrapper;
    let article;
    let canvas;

    async function open(props = {}) {
        article = reactive({ articleId: null, dirty: false, saving: false, ...props });
        wrapper = mount({
            setup() {
                canvas = useEditorLogic(article);
                return () => h('div');
            }
        }, { global: { provide: { workspaceAccountProfile: ref({ id: 14, userId: 7 }) } } });
        await flushPromises();
    }

    beforeEach(() => {
        vi.resetAllMocks();
        vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
        queryArticle.mockResolvedValue(draft);
    });

    afterEach(() => {
        wrapper?.unmount();
        vi.useRealTimers();
        localStorage.clear();
    });

    it('starts blank without pulling an unrelated local draft or creating an article', async () => {
        saveDraft(7, null, { title: '旧草稿', content: '旧正文' });
        await open();
        expect(canvas.title.value).toBe('');
        expect(canvas.editor.value.isEmpty).toBe(true);
        expect(canvas.statusText.value).toBe('新草稿');
        await vi.advanceTimersByTimeAsync(2500);
        expect(confirmAction).not.toHaveBeenCalled();
        expect(queryArticle).not.toHaveBeenCalled();
        expect(saveDraftArticle).not.toHaveBeenCalled();
    });

    it('preserves pending body edits and uses the renamed version for the next autosave', async () => {
        await open({ articleId: 42 });
        canvas.editor.value.commands.insertContent('新段落');
        const pending = Promise.withResolvers();
        renameArticle.mockReturnValueOnce(pending.promise);
        const rename = canvas.renameTitle('新标题');
        await vi.advanceTimersByTimeAsync(2500);
        expect(saveDraftArticle).not.toHaveBeenCalled();
        expect(renameArticle).toHaveBeenCalledExactlyOnceWith({
            articleId: 42, originalTitle: '文章标题', title: '新标题', currentVersionNo: 5
        });
        pending.resolve({ articleId: 42, status: 0, currentVersionNo: 6, updatedAt: '2020-08-01 09:25:00' });
        await rename;
        expect(article.dirty).toBe(true);
        expect(canvas.editor.value.getText()).toContain('新段落');
        expect(canvas.editor.value.can().undo()).toBe(true);
        saveDraftArticle.mockResolvedValue({ articleId: 42, status: 0, currentVersionNo: 7 });
        await vi.advanceTimersByTimeAsync(2500);
        expect(saveDraftArticle).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
            title: '新标题', currentVersionNo: 6, updatedAt: '2020-08-01 09:25:00', content: expect.stringContaining('新段落')
        }));
    });

    it('leaves the title and version intact when renaming fails', async () => {
        await open({ articleId: 42 });
        renameArticle.mockRejectedValueOnce(new Error('版本冲突'));
        await expect(canvas.renameTitle('新标题')).rejects.toThrow('版本冲突');
        expect(canvas.title.value).toBe(draft.title);
        expect(article.versionNo).toBe(5);
        expect(article.saving).toBe(false);
        expect(article.dirty).toBe(false);
    });

    it('hydrates without an undo step or a save, then autosaves a metadata edit with original Markdown', async () => {
        await open({ articleId: 42 });
        expect(canvas.title.value).toBe('文章标题');
        expect(canvas.editor.value.getText().trim()).toBe('正文');
        expect(canvas.editor.value.can().undo()).toBe(false);
        expect(canvas.publishForm.value.abstractText).toBe('文章摘要');
        expect(article.dirty).toBe(false);
        await vi.advanceTimersByTimeAsync(2500);
        expect(saveDraftArticle).not.toHaveBeenCalled();

        saveDraftArticle.mockResolvedValue({ articleId: 42, status: 0, currentVersionNo: 6 });
        canvas.publishForm.value.abstractText = '修改摘要';
        expect(article.dirty).toBe(true);
        await vi.advanceTimersByTimeAsync(2100);
        expect(saveDraftArticle).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
            id: 42, title: draft.title, updatedAt: draft.updatedAt, currentVersionNo: 5, abstractText: '修改摘要',
            creationStatements: ['AI_ASSISTED'], content: draft.content, contentFormat: 'MARKDOWN'
        }));
        expect(canvas.currentVersionNo.value).toBe(6);
        expect(article.dirty).toBe(false);
    });

    it('serializes the first save and in-flight edits against the returned article id and version', async () => {
        await open();
        const first = Promise.withResolvers();
        saveDraftArticle.mockReturnValueOnce(first.promise)
            .mockResolvedValueOnce({ articleId: 55, status: 0, currentVersionNo: 2 });
        canvas.title.value = '新文章';
        const saving = canvas.submitSaveDraft();
        expect(article.saving).toBe(true);
        canvas.editor.value.commands.insertContent('新正文');
        await vi.advanceTimersByTimeAsync(2500);
        expect(saveDraftArticle).toHaveBeenCalledTimes(1);
        first.resolve({ articleId: 55, status: 0, currentVersionNo: 1, updatedAt: '2026-09-01 09:00:00' });
        await saving;
        expect(article).toMatchObject({ articleId: 55, dirty: true, saving: false });
        await vi.advanceTimersByTimeAsync(2100);
        expect(saveDraftArticle).toHaveBeenCalledTimes(2);
        expect(saveDraftArticle).toHaveBeenLastCalledWith(expect.objectContaining({
            id: 55, updatedAt: '2026-09-01 09:00:00', currentVersionNo: 1,
            content: '<p>新正文</p>', contentFormat: 'HTML'
        }));
        expect(article).toMatchObject({ dirty: false, saving: false });
    });

    it.each([
        ['<h2>开头</h2><p>正文</p><h2>结尾</h2>', 1],
        ['<img src="/photo.jpg" alt="封面">', 0],
        ['', 1]
    ])('initializes selection at the start of %s without stealing focus', async (content, from) => {
        queryArticle.mockResolvedValueOnce({ ...draft, content, contentFormat: 'HTML' });
        await open({ articleId: 42 });
        expect(canvas.editor.value.state.selection.from).toBe(from);
        expect(canvas.editor.value.isFocused).toBe(false);
        expect(article.dirty).toBe(false);
    });

    it('checks the manuscript before opening publishing and rechecks it before submission', async () => {
        await open();
        canvas.openPublishDialog();
        expect(notify.warning).toHaveBeenLastCalledWith('请输入标题');
        canvas.title.value = '标题';
        canvas.openPublishDialog();
        expect(notify.warning).toHaveBeenLastCalledWith('请输入正文');
        expect(canvas.publishDialogVisible.value).toBe(false);
        canvas.editor.value.commands.insertContent('正文');
        canvas.openPublishDialog();
        expect(canvas.publishDialogVisible.value).toBe(true);
        canvas.title.value = ' ';
        expect(canvas.confirmPublish()).toBe(false);
        expect(canvas.publishDialogVisible.value).toBe(true);
        expect(publishArticle).not.toHaveBeenCalled();
    });

    it('publishes once, cancels queued autosave and locks a pending article', async () => {
        await open({ articleId: 42 });
        publishArticle.mockResolvedValue({ articleId: 42, status: 1, currentVersionNo: 6 });
        canvas.title.value = '最终版本';
        expect(await canvas.confirmPublish()).toBe(true);
        expect(canvas.statusText.value).toBe('待审核');
        expect(canvas.editor.value.isEditable).toBe(false);
        expect(article.dirty).toBe(false);
        expect(await canvas.submitSaveDraft()).toBe(false);
        expect(await canvas.unpublishForEditing()).toBe(false);
        await vi.advanceTimersByTimeAsync(2500);
        expect(publishArticle).toHaveBeenCalledTimes(1);
        expect(unpublishArticle).not.toHaveBeenCalled();
        expect(saveDraftArticle).not.toHaveBeenCalled();
    });

    it('requires confirmation before withdrawing a published article and refreshes its lock', async () => {
        queryArticle.mockResolvedValueOnce({ ...draft, status: 2 })
            .mockResolvedValueOnce({ ...draft, status: 3, updatedAt: '2026-10-01 09:00:00' });
        await open({ articleId: 42 });
        expect(canvas.editor.value.isEditable).toBe(false);
        confirmAction.mockRejectedValueOnce('cancel').mockResolvedValueOnce('confirm');
        expect(await canvas.unpublishForEditing()).toBe(false);
        expect(unpublishArticle).not.toHaveBeenCalled();
        expect(await canvas.unpublishForEditing()).toBe(true);
        expect(unpublishArticle).toHaveBeenCalledExactlyOnceWith(42);
        expect(canvas.editor.value.isEditable).toBe(true);
        canvas.title.value = '重新编辑';
        saveDraftArticle.mockResolvedValue({ articleId: 42, status: 3, currentVersionNo: 6 });
        await canvas.submitSaveDraft();
        expect(saveDraftArticle).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
            id: 42, updatedAt: '2026-10-01 09:00:00'
        }));
        expect(canvas.articleStatus.value).toBe(3);
    });

    it('previews a generated article on load failure without allowing a stale write and can retry', async () => {
        queryArticle.mockRejectedValueOnce(new Error('暂不可用'));
        await open({ articleId: 42, seed: { articleId: 42, title: '生成稿', content: '## 预览', versionNo: 4 } });
        expect(canvas.articleLoadError.value).toBe('暂不可用');
        expect(canvas.editor.value.getText().trim()).toBe('预览');
        expect(canvas.editor.value.isEditable).toBe(false);
        expect(await canvas.submitSaveDraft()).toBe(false);
        expect(article.dirty).toBe(false);
        await canvas.loadArticle();
        expect(canvas.editor.value.isEditable).toBe(true);
        expect(canvas.editor.value.getText().trim()).toBe('正文');
        expect(canvas.currentVersionNo.value).toBe(5);
    });

    it('keeps a generated answer without a persisted id in the canvas until explicitly saved or edited', async () => {
        await open({ seed: { title: '生成稿', summary: '摘要', content: '**生成内容**' } });
        expect(article.dirty).toBe(true);
        confirmAction.mockRejectedValueOnce('close');
        expect(await canvas.confirmNavigation()).toBe(false);
        await vi.advanceTimersByTimeAsync(2500);
        expect(saveDraftArticle).not.toHaveBeenCalled();
        saveDraftArticle.mockResolvedValue({ articleId: 42, status: 0, currentVersionNo: 1 });
        await canvas.submitSaveDraft();
        expect(saveDraftArticle).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
            id: null, title: '生成稿', abstractText: '摘要', creationStatements: ['AI_ASSISTED']
        }));
    });

    it('keeps a failed save dirty and blocks navigation', async () => {
        await open({ articleId: 42 });
        canvas.title.value = '新标题';
        confirmAction.mockResolvedValue('confirm');
        saveDraftArticle.mockRejectedValue(new Error('版本冲突'));
        expect(await canvas.confirmNavigation()).toBe(false);
        expect(article).toMatchObject({ dirty: true, saving: false });
        expect(canvas.saveState.value).toBe('error');
        expect(notify.error).toHaveBeenCalledWith('版本冲突');
    });

    it('only restores unsynced changes from the same article version after confirmation', async () => {
        saveDraft(7, 42, { ...draft, title: '本地草稿', articleType: 'TRANSLATION' });
        confirmAction.mockResolvedValue('confirm');
        await open({ articleId: 42 });
        expect(canvas.title.value).toBe('本地草稿');
        expect(canvas.publishForm.value.articleType).toBe('TRANSLATION');
        expect(canvas.publishForm.value.creationStatements).toEqual(['AI_ASSISTED']);
        expect(article.dirty).toBe(true);
        wrapper.unmount();
        queryArticle.mockResolvedValueOnce({ ...draft, currentVersionNo: 6 });
        await open({ articleId: 42 });
        expect(canvas.title.value).toBe('文章标题');
        expect(confirmAction).toHaveBeenCalledTimes(1);
        expect(article.dirty).toBe(false);
    });

    it('ignores a late response and stays silent after another canvas replaces this one', async () => {
        const pending = Promise.withResolvers();
        saveDraftArticle.mockReturnValueOnce(pending.promise);
        await open();
        canvas.title.value = '即将切换';
        const previous = article;
        const saving = canvas.submitSaveDraft(true);
        wrapper.unmount();
        await open({ articleId: 42 });
        pending.resolve({ articleId: 56, status: 0, currentVersionNo: 2 });
        expect(await saving).toBe(false);
        expect(previous.articleId).toBeNull();
        expect(article.articleId).toBe(42);
        expect(canvas.currentVersionNo.value).toBe(5);
        expect(notify.success).not.toHaveBeenCalled();
    });

    it('ignores stale article reads including an error after the editor has unmounted', async () => {
        const first = Promise.withResolvers();
        queryArticle.mockReturnValueOnce(first.promise);
        await open({ articleId: 42 });
        await canvas.loadArticle();
        first.resolve({ ...draft, title: '旧版本' });
        await flushPromises();
        expect(canvas.title.value).toBe(draft.title);
        const last = Promise.withResolvers();
        queryArticle.mockReturnValueOnce(last.promise);
        const loading = canvas.loadArticle();
        wrapper.unmount();
        last.reject(new Error('已切换'));
        await loading;
        expect(canvas.articleLoadError.value).toBe('');
    });

    it('submits a moderation revision without normal save, publish or a chat session', async () => {
        getModerationRevisionBase.mockResolvedValue({ title: '原标题', summary: '摘要', content: '**正文**', contentFormat: 'MARKDOWN' });
        await open({ articleId: 42, moderationId: 8 });
        expect(article.dirty).toBe(false);
        canvas.title.value = '修订标题';
        expect(article.dirty).toBe(true);
        await vi.advanceTimersByTimeAsync(2500);
        expect(await canvas.sendModerationRevision('补充来源')).toBe(true);
        expect(submitModerationRevision).toHaveBeenCalledExactlyOnceWith(42, 8, {
            title: '修订标题', summary: '摘要', content: '**正文**', contentFormat: 'MARKDOWN', reason: '补充来源'
        });
        expect(queryArticle).not.toHaveBeenCalled();
        expect(saveDraftArticle).not.toHaveBeenCalled();
        expect(publishArticle).not.toHaveBeenCalled();
        expect(canvas.editor.value.isEditable).toBe(false);
        expect(article.dirty).toBe(false);
    });
});
