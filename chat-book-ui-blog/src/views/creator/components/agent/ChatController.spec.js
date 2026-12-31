// @vitest-environment jsdom

import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { reactive } from 'vue';

import ChatController from './ChatController.vue';
import WritingPermissionPicker from './WritingPermissionPicker.vue';
import { isAgentToolAvailable } from '@/views/creator/_domain/agent.js';
import { resolveCompletedStreamingMessage } from '@/views/creator/_domain/agent-message.js';

enableAutoUnmount(afterEach);
afterEach(() => vi.unstubAllGlobals());

const mockStore = reactive({
    approvalMode: 'manual',
    selectPermission: vi.fn(),
    setProjectFiles: vi.fn(),
    sessionHeading: '',
    currentSceneLabel: '讨论共创',
    nextSceneLabel: '首稿生成',
    currentSceneSubtitle: '围绕主题逐步收敛',
    switchReason: '',
    generatingDraft: false,
    hasMessages: true,
    chatting: false,
    loadingSession: false,
    hasPendingInteractiveForm: false,
    isDraftReady: true,
    currentScene: 'DISCUSS',
    canGenerateFirstDraft: false,
    sceneFooterHint: '继续讨论',
    creatingSession: false,
    interruptingChat: false,
    chatPreviewSettled: false,
    latestUserEditableMessage: '',
    visibleMessages: [],
    messageDraft: '',
    submitMessageDraft: vi.fn(),
    sendMessage: vi.fn(),
    interruptChat: vi.fn(),
    submitInteractiveForm: vi.fn(),
    decideWorkspaceTool: vi.fn(),
    refreshWorkspaceContext: vi.fn()
});

vi.mock('./ModelPicker.vue', () => ({
    default: { template: '<button type="button" aria-label="模型和思考强度" />' }
}));

vi.mock('@/store/agentStudio.js', () => ({
    useAgentStudioStore: () => mockStore
}));

vi.mock('@/views/creator/_domain/agent.js', async (importOriginal) => ({
    ...await importOriginal(),
    isAgentToolAvailable: vi.fn().mockResolvedValue(true)
}));

vi.mock('@/components/common/rich-text/content-pipeline.js', () => ({
    buildRichTextHtml: (content) => content
}));

vi.mock('@/components/common/rich-text/RichTextViewer.vue', () => ({
    default: {
        props: ['html'],
        template: '<div class="rich-text-viewer">{{ html }}</div>'
    }
}));

vi.mock('@/views/creator/components/agent/StreamingMessageRenderer.vue', () => ({
    default: {
        props: ['content', 'streaming'],
        template: '<div class="streaming-renderer" :data-streaming="String(streaming)">{{ content }}</div>'
    }
}));

vi.mock('@/views/creator/components/agent/InteractiveFormCard.vue', () => ({
    default: {
        props: ['message'],
        template: '<div class="interactive-form-card">{{ message.content }}</div>'
    }
}));

describe('ChatController', () => {
    function selectArticle(tool, title) {
        const article = { articleId: 42, title: '当前稿件' };
        mockStore.targetArticleId = article.articleId;
        mockStore.workspaceContext = { ...article, status: 'DRAFT', versionNo: 1, tools: [{ id: tool, title }] };
        return { tool, title, article, draftVersion: 1 };
    }

    beforeEach(() => {
        mockStore.sessionHeading = '';
        mockStore.branchSource = null;
        mockStore.currentSceneLabel = '讨论共创';
        mockStore.nextSceneLabel = '首稿生成';
        mockStore.currentSceneSubtitle = '围绕主题逐步收敛';
        mockStore.switchReason = '';
        mockStore.generatingDraft = false;
        mockStore.hasMessages = true;
        mockStore.chatting = false;
        mockStore.loadingSession = false;
        mockStore.hasPendingInteractiveForm = false;
        mockStore.isDraftReady = true;
        mockStore.currentScene = 'DISCUSS';
        mockStore.canGenerateFirstDraft = false;
        mockStore.writingNotebook = null;
        mockStore.draft = null;
        mockStore.targetArticleId = null;
        mockStore.workspaceContext = null;
        mockStore.sessionId = null;
        mockStore.editableTail = null;
        mockStore.sceneFooterHint = '继续讨论';
        mockStore.creatingSession = false;
        mockStore.interruptingChat = false;
        mockStore.chatPreviewSettled = false;
        mockStore.chatStreamingStatusText = '';
        mockStore.chatConnectionNotice = '';
        mockStore.contextUsage = null;
        mockStore.latestUserEditableMessage = '';
        mockStore.visibleMessages = [];
        mockStore.messageDraft = '';
        vi.clearAllMocks();
        mockStore.submitMessageDraft.mockImplementation(() => { mockStore.messageDraft = ''; });
    });

    it('shows thinking progress without a reasoning summary', async () => {
        const item = { id: 'thinking:1', kind: 'thinking', title: '思考', status: 'running' };
        mockStore.visibleMessages = [{
            id: 1, role: 'assistant', messageType: 'text', streaming: true,
            content: '', activity: { items: [item] }
        }];
        const wrapper = mount(ChatController);

        expect(wrapper.get('.activity-summary').text()).toBe('正在思考…');
        expect(wrapper.find('.reasoning').exists()).toBe(false);
        mockStore.visibleMessages[0].activity.items[0].status = 'completed';
        await wrapper.vm.$nextTick();
        expect(wrapper.get('.activity-summary').text()).toBe('已完成思考');
        expect(wrapper.get('.activity-detail').text()).toBe('本轮未保存思考内容');
    });

    it('shows thinking content directly inside the expanded activity', () => {
        mockStore.visibleMessages = [{
            id: 1, role: 'assistant', messageType: 'text', content: '正式答复',
            activity: { items: [{
                id: 'thinking:1', kind: 'thinking', title: '思考内容',
                status: 'completed', detail: '先分析上下文。'
            }] }
        }];
        const wrapper = mount(ChatController);
        expect(wrapper.get('.reasoning .activity-detail').text()).toBe('先分析上下文。');
        expect(wrapper.find('.reasoning summary').exists()).toBe(false);
    });

    it('shows the current session title without the old scene badge', () => {
        mockStore.sessionHeading = '城市骑行记录';
        const wrapper = mount(ChatController);

        expect(wrapper.get('.chat-toolbar h1').text()).toBe('城市骑行记录');
        expect(wrapper.get('.chat-toolbar').text()).not.toContain('讨论共创');
    });

    it('displays the latest model input and context capacity next to the model picker', async () => {
        const wrapper = mount(ChatController);
        expect(wrapper.find('.context-usage').exists()).toBe(false);
        mockStore.contextUsage = { inputTokens: 84_000, windowTokens: 475_000, model: 'fixture-model' };
        await wrapper.vm.$nextTick();
        const tooltip = wrapper.get('.composer-end [role="tooltip"]');
        expect(tooltip.text()).toContain('18% 已用');
        expect(tooltip.text()).toContain('已用 84k，共 475k tokens');
        expect(tooltip.text()).not.toContain('fixture-model');
        mockStore.contextUsage = { inputTokens: 4_281, windowTokens: 1_048_576 };
        await wrapper.vm.$nextTick();
        expect(tooltip.text()).toContain('<1% 已用');
        expect(tooltip.text()).toContain('已用 4.28k，共 1.05m tokens');
        mockStore.contextUsage = { inputTokens: 200, windowTokens: null };
        await wrapper.vm.$nextTick();
        expect(tooltip.text()).toContain('已用 200 tokens · 上限未知');
        expect(wrapper.find('.context-ring-fill').exists()).toBe(false);
        mockStore.contextUsage = null;
        await wrapper.vm.$nextTick();
        expect(wrapper.find('.context-usage').exists()).toBe(false);
    });

    it.each(['CHAT', 'WRITING'])('removes the fixed plan and generation shortcuts in %s mode', (mode) => {
        mockStore.canGenerateFirstDraft = true;
        mockStore.sessionId = 11;
        mockStore.writingNotebook = { mode, planVersion: 3, plan: { outline: ['首节', '次节'] } };
        const wrapper = mount(ChatController);
        expect(wrapper.find('.chat-toolbar').exists()).toBe(false);
        expect(wrapper.find('.writing-plan').exists()).toBe(false);
        expect(wrapper.text()).not.toMatch(/生成大纲|更新大纲|按节生成首稿|按计划生成首稿/);
        expect(wrapper.get('.message-composer textarea').element.disabled).toBe(false);
    });

    it('keeps the branch title and canvas action without a source link or tools menu', () => {
        selectArticle('review_draft', '审稿');
        mockStore.sessionHeading = '分支 · 城市骑行记录';
        mockStore.branchSource = { sessionId: 11, messageId: 18 };
        const wrapper = mount(ChatController, {
            slots: { actions: '<button aria-label="展开写作画布" />' }
        });
        const toolbar = wrapper.get('.chat-toolbar');
        expect(toolbar.get('h1').text()).toBe('分支 · 城市骑行记录');
        expect(toolbar.text()).not.toContain('返回原回答');
        expect(toolbar.find('[aria-label="展开写作画布"]').exists()).toBe(true);
        expect(toolbar.find('[aria-label="工具"]').exists()).toBe(false);
    });

    it('shows model, stop and reconnect progress without hiding partial text', async () => {
        mockStore.chatting = true;
        mockStore.chatStreamingStatusText = '正在调用 fixture-model…';
        mockStore.visibleMessages = [{ id: 1, role: 'assistant', messageType: 'text', streaming: true, content: '' }];
        const wrapper = mount(ChatController);
        const composer = wrapper.get('.message-composer');
        expect(composer.text()).not.toContain(mockStore.chatStreamingStatusText);
        expect(composer.find('[aria-label="模型和思考强度"]').exists()).toBe(true);
        expect(composer.find('[aria-label="打断回复"]').exists()).toBe(true);
        expect(wrapper.get('.streaming-hint').text()).toContain(mockStore.chatStreamingStatusText);
        mockStore.interruptingChat = true;
        await wrapper.vm.$nextTick();
        expect(wrapper.get('.streaming-hint').text()).toContain('正在停止回复');
        mockStore.visibleMessages[0].content = '已经收到的内容';
        mockStore.chatConnectionNotice = '连接已断开，正在重连…';
        await wrapper.vm.$nextTick();
        expect(wrapper.get('.streaming-hint').text()).toContain('正在重连');
        expect(wrapper.get('.streaming-renderer').text()).toBe('已经收到的内容');
    });

    it('uses recorded approval status instead of premature success text from older conversations', async () => {
        const payload = { tool: 'start_article_draft', title: '生成文章草稿', approvalId: 'draft', sessionId: 11 };
        mockStore.visibleMessages = [{
            id: 22, role: 'assistant', messageType: 'tool_approval', payload, content: '已生成首稿。',
            activity: { items: [{ id: 'draft', approvalId: 'draft', kind: 'tool', title: payload.title, status: 'stopped' }] }
        }, { id: 23, role: 'user', messageType: 'text', content: '下一轮' }];
        const wrapper = mount(ChatController);
        expect(wrapper.get('.activity-summary').text()).toContain('生成文章草稿 · 已停止');
        expect(wrapper.text()).not.toContain('已生成首稿。');
        mockStore.visibleMessages[0].activity.items[0].status = 'completed';
        await flushPromises();
        expect(wrapper.get('.activity-summary').text()).toContain('生成文章草稿 · 已完成');
    });

    it('allows plan approval in an unbound chat only while the plan version matches', async () => {
        mockStore.sessionId = 11;
        const tool = 'update_writing_plan';
        mockStore.workspaceContext = { articleId: null, status: 'UNBOUND', plan: { version: 2 },
            tools: [{ id: tool, title: '修改写作计划' }] };
        const payload = { tool, title: '修改写作计划', approvalId: 'plan', sessionId: 11, planVersion: 2 };
        mockStore.visibleMessages = [{ id: 23, role: 'assistant', messageType: 'tool_approval', payload }];
        const wrapper = mount(ChatController);
        await flushPromises();
        expect(wrapper.find('.chat-toolbar').exists()).toBe(false);
        expect(wrapper.get('.approval-actions button:last-child').element.disabled).toBe(false);
        mockStore.workspaceContext.plan.version = 3;
        await flushPromises();
        expect(wrapper.get('.approval-warning').text()).toContain('写作计划已变化');
        expect(wrapper.get('.approval-actions button:last-child').element.disabled).toBe(true);
    });

    it('asks for tool approval above the composer and forwards the confirmed action', async () => {
        mockStore.sessionId = 11;
        mockStore.decideWorkspaceTool.mockResolvedValue(true);
        const proposal = {
            tool: 'start_article_draft', approvalId: 'approved-draft', sessionId: 11,
            title: '打开编辑器并生成首稿', plan: { goal: '城市骑行记录', outline: ['路线选择'] }
        };
        mockStore.visibleMessages = [resolveCompletedStreamingMessage({}, {
            finalMessage: { id: 13, role: 'ASSISTANT', messageType: 'tool_approval',
                content: '可以开始创作。', payload: JSON.stringify(proposal) }
        })];
        const wrapper = mount(ChatController);
        await flushPromises();

        const panel = wrapper.get('.chat-footer .tool-approval');
        expect(panel.text()).toContain('路线选择');
        expect(wrapper.find('.chat-body .tool-approval').exists()).toBe(false);
        expect(mockStore.decideWorkspaceTool).not.toHaveBeenCalled();
        const approve = panel.findAll('button').find(button => button.text() === '确认生成');
        await approve.trigger('click');
        await flushPromises();

        expect(mockStore.decideWorkspaceTool).toHaveBeenCalledWith(proposal, true, undefined, false);
        expect(wrapper.find('.open-draft').exists()).toBe(false);
    });

    it('keeps draft approval actions visible beside the collapsed Markdown plan', async () => {
        mockStore.sessionId = 11;
        const markdown = '# 提示词工程入门\n\n## 一、写作目标\n\n介绍常用方法。';
        mockStore.visibleMessages = [resolveCompletedStreamingMessage({}, {
            finalMessage: { id: 14, role: 'ASSISTANT', messageType: 'tool_approval', payload: {
                tool: 'start_article_draft', approvalId: 'markdown-draft', sessionId: 11, planVersion: 1,
                title: '生成文章草稿', plan: {
                    goal: '提示词工程入门', outline: ['一、写作目标'], materials: [markdown]
                }
            } }
        })];
        const wrapper = mount(ChatController);
        await flushPromises();

        const panel = wrapper.get('.tool-approval');
        const details = panel.get('details.draft-plan');
        expect(details.element.open).toBe(false);
        expect(details.get('summary').text()).toBe('查看写作计划');
        expect(details.find('ol').exists()).toBe(false);
        expect(panel.get('.plan-version').text()).toBe('写作计划 v1');
        expect(panel.get('.approval-actions').text()).toContain('确认生成');
        expect(details.find('button').exists()).toBe(false);
    });

    it('shows editor access only after a tool proposal for the current session', async () => {
        mockStore.sessionId = 11;
        mockStore.draft = { draftId: 24, versionNo: 1, content: '生成的正文' };
        const proposal = { ...selectArticle('open_draft_editor', '在编辑器中打开草稿'), approvalId: 'open', sessionId: 11 };
        mockStore.visibleMessages = [resolveCompletedStreamingMessage({}, {
            finalMessage: { id: 15, role: 'ASSISTANT', messageType: 'tool_approval', payload: proposal }
        })];
        mockStore.decideWorkspaceTool.mockResolvedValue(true);
        const wrapper = mount(ChatController);
        await flushPromises();
        expect(wrapper.find('.chat-toolbar').exists()).toBe(false);
        expect(mockStore.decideWorkspaceTool).not.toHaveBeenCalled();
        const button = wrapper.get('.tool-approval').findAll('button').find(item => item.text() === '允许本次操作');
        await button.trigger('click');
        expect(mockStore.decideWorkspaceTool).toHaveBeenCalledWith(proposal, true, undefined, false);
        mockStore.sessionId = 12;
        expect(mount(ChatController).find('.tool-approval').exists()).toBe(false);
    });

    it('accepts a follow-up after the resumed reply replaces the approval panel', async () => {
        mockStore.sessionId = 11;
        mockStore.visibleMessages = [resolveCompletedStreamingMessage({}, {
            finalMessage: { id: 16, role: 'ASSISTANT', messageType: 'tool_approval', payload: {
                ...selectArticle('read_article_draft', '读取当前草稿'), approvalId: 'read-draft', sessionId: 11
            } }
        })];
        const decision = Promise.withResolvers();
        mockStore.decideWorkspaceTool.mockReturnValueOnce(decision.promise);
        const wrapper = mount(ChatController);
        await flushPromises();

        const textarea = wrapper.get('.message-composer textarea');
        await wrapper.get('.tool-approval button:last-child').trigger('click');
        expect(textarea.element.disabled).toBe(true);

        mockStore.chatting = true;
        const reply = { id: 17, role: 'assistant', messageType: 'text', content: '已读取当前草稿。', streaming: true };
        mockStore.visibleMessages.push(reply);
        await flushPromises();
        expect(wrapper.find('.tool-approval').exists()).toBe(false);

        decision.resolve(true);
        mockStore.visibleMessages[1] = { ...reply, streaming: false };
        mockStore.chatting = false;
        await flushPromises();

        expect(textarea.element.disabled).toBe(false);
        await textarea.setValue('继续讨论这篇草稿');
        await textarea.trigger('keydown', { key: 'Enter' });
        expect(mockStore.submitMessageDraft).toHaveBeenCalledOnce();
    });

    it('waits for a second explicit confirmation before completing deletion', async () => {
        mockStore.sessionId = 11;
        const proposal = { ...selectArticle('delete_article_draft', '删除草稿'), approvalId: 'remove', sessionId: 11 };
        mockStore.visibleMessages = [resolveCompletedStreamingMessage({}, {
            finalMessage: { id: 18, role: 'ASSISTANT', messageType: 'tool_approval', payload: proposal }
        })];
        mockStore.decideWorkspaceTool.mockResolvedValueOnce({ requiresSecondConfirmation: true }).mockResolvedValueOnce(true);
        const wrapper = mount(ChatController);
        await flushPromises();
        await wrapper.get('.tool-approval button[type="button"]:last-child').trigger('click');
        await flushPromises();

        expect(wrapper.get('.tool-approval h2').text()).toBe('再次确认删除草稿');
        expect(mockStore.decideWorkspaceTool.mock.calls).toEqual([[proposal, true, undefined, false]]);
        mockStore.targetArticleId = 43;
        await flushPromises();
        expect(wrapper.get('.approval-warning').text()).toContain('另一篇文章');
        expect(wrapper.get('.approval-actions button:last-child').element.disabled).toBe(true);
        mockStore.targetArticleId = 42;
        await flushPromises();
        await wrapper.get('.approval-actions button:last-child').trigger('click');
        await flushPromises();

        expect(mockStore.decideWorkspaceTool.mock.calls[1]).toEqual([proposal, true, undefined, true]);
        expect(wrapper.find('.tool-approval').exists()).toBe(false);
    });

    it('requests a fresh publication review for a newer saved version without approving either version', async () => {
        mockStore.sessionId = 11;
        const payload = { ...selectArticle('publish_article_draft', '提交发布'), approvalId: 'old', sessionId: 11 };
        mockStore.visibleMessages = [{ id: 12, role: 'assistant', messageType: 'tool_approval', payload }];
        mockStore.workspaceContext.versionNo = 2;
        mockStore.decideWorkspaceTool.mockResolvedValueOnce(true);
        const wrapper = mount(ChatController, { props: { publication: { articleId: 42, version: 2 } } });
        await flushPromises();
        const retry = wrapper.get('.approval-warning button');
        expect(retry.text()).toBe('重新核对 v2');
        expect(wrapper.get('.approval-actions button:last-child').element.disabled).toBe(true);
        await retry.trigger('click');
        await flushPromises();
        expect(mockStore.decideWorkspaceTool).toHaveBeenCalledExactlyOnceWith(payload, false);
        expect(mockStore.sendMessage).toHaveBeenCalledExactlyOnceWith('请重新核对稿件 v2 的发布信息。', null, payload.tool);
    });

    it('identifies the target and blocks stale approval until the workspace can be verified', async () => {
        mockStore.sessionId = 11;
        const payload = { ...selectArticle('review_draft', '审稿'), approvalId: 'review', sessionId: 11 };
        mockStore.visibleMessages = [{ id: 12, role: 'assistant', messageType: 'tool_approval', payload }];
        mockStore.workspaceContext.versionNo = 2;
        const wrapper = mount(ChatController);
        await flushPromises();
        const approve = wrapper.get('.approval-actions button:last-child');
        expect(wrapper.get('.approval-target').text()).toMatch(/当前稿件.*#42.*v1/);
        expect(wrapper.get('.approval-warning').text()).toContain('文章版本已变化');
        expect(approve.element.disabled).toBe(true);
        expect(wrapper.get('.approval-actions button:first-child').element.disabled).toBe(false);
        mockStore.workspaceContext.versionNo = 1;
        mockStore.workspaceContext.tools = [];
        await flushPromises();
        expect(approve.element.disabled).toBe(true);
        mockStore.workspaceContext = null;
        await flushPromises();
        expect(approve.element.disabled).toBe(true);
        mockStore.refreshWorkspaceContext.mockImplementationOnce(() => selectArticle('review_draft', '审稿'));
        await wrapper.get('.approval-warning button').trigger('click');
        await flushPromises();
        expect(mockStore.refreshWorkspaceContext).toHaveBeenCalledOnce();
        expect(approve.element.disabled).toBe(false);
        expect(mockStore.decideWorkspaceTool).not.toHaveBeenCalled();
    });

    it('shows only the active session approval and ignores earlier availability checks', async () => {
        const firstCheck = Promise.withResolvers();
        isAgentToolAvailable.mockReturnValueOnce(firstCheck.promise);
        const firstProposal = { tool: 'read_article_draft', approvalId: 'read', sessionId: 11, title: '读取第一篇草稿' };
        const secondProposal = { ...firstProposal, sessionId: 12, title: '读取第二篇草稿' };
        mockStore.sessionId = 11;
        mockStore.visibleMessages = [{ id: 19, role: 'assistant', messageType: 'tool_approval', payload: firstProposal }];
        const wrapper = mount(ChatController);
        expect(wrapper.find('.tool-approval').exists()).toBe(false);

        mockStore.sessionId = 12;
        mockStore.loadingSession = true;
        await flushPromises();
        expect(wrapper.find('.tool-approval').exists()).toBe(false);

        mockStore.visibleMessages = [{ id: 20, role: 'assistant', messageType: 'tool_approval', payload: secondProposal }];
        mockStore.loadingSession = false;
        await flushPromises();
        firstCheck.resolve(false);
        await flushPromises();

        expect(wrapper.get('.tool-approval h2').text()).toBe('读取第二篇草稿');
        expect(isAgentToolAvailable.mock.calls).toEqual([
            [{ sessionId: 11, approvalId: 'read' }],
            [{ sessionId: 12, approvalId: 'read' }]
        ]);
    });

    it('shows a direct reply without the previous writing context', () => {
        mockStore.writingNotebook = { mode: 'WRITING' };
        mockStore.draft = { draftId: 24, versionNo: 3 };
        mockStore.visibleMessages = [resolveCompletedStreamingMessage({}, {
            finalMessage: {
                id: 100, role: 'ASSISTANT', messageType: 'text', content: '好啊，聊两句。',
                payload: { directReply: true }
            }
        })];
        const wrapper = mount(ChatController);
        expect(wrapper.text()).toContain('好啊，聊两句。');
        expect(wrapper.find('.chat-context').exists()).toBe(false);
        expect(wrapper.findAll('button').some(item => item.text() === '选择项目资料')).toBe(false);
    });

    it('renders streaming assistant messages with streaming renderer only', () => {
        mockStore.visibleMessages = [{
            id: 'assistant-1',
            role: 'assistant',
            messageType: 'text',
            content: '正在逐字增长',
            previewText: '正在逐字增长',
            streaming: true
        }];

        const wrapper = mount(ChatController, {
            global: {
                stubs: {
                    'UiButton': { template: '<button><slot /></button>' },
                    'UiInput': { template: '<textarea />' },
                    'UiIcon': { template: '<i><slot /></i>' },
                    'UiSkeleton': { template: '<div class="skeleton"></div>' }
                }
            }
        });

        expect(wrapper.find('.streaming-renderer').text()).toContain('正在逐字增长');
        expect(wrapper.find('.streaming-renderer').attributes('data-streaming')).toBe('true');
        expect(wrapper.find('.rich-text-viewer').exists()).toBe(false);
    });

    it('keeps completed assistant text on the shared assistant renderer', () => {
        mockStore.visibleMessages = [{
            id: 'assistant-2',
            role: 'assistant',
            messageType: 'text',
            content: '已经完成的回复',
            streaming: false
        }];

        const wrapper = mount(ChatController, {
            global: {
                stubs: {
                    'UiButton': { template: '<button><slot /></button>' },
                    'UiInput': { template: '<textarea />' },
                    'UiIcon': { template: '<i><slot /></i>' },
                    'UiSkeleton': { template: '<div class="skeleton"></div>' }
                }
            }
        });

        expect(wrapper.find('.streaming-renderer').text()).toContain('已经完成的回复');
        expect(wrapper.find('.streaming-renderer').attributes('data-streaming')).toBe('false');
        expect(wrapper.find('.rich-text-viewer').exists()).toBe(false);
    });

    it('follows fast replies until the reader scrolls up and resumes at the latest message', async () => {
        let onResize;
        vi.stubGlobal('ResizeObserver', class {
            constructor(callback) { onResize = callback; }
            observe() {}
            disconnect() {}
        });
        const frames = new Map();
        let frameId = 0;
        vi.stubGlobal('requestAnimationFrame', (callback) => {
            frames.set(++frameId, callback);
            return frameId;
        });
        vi.stubGlobal('cancelAnimationFrame', (id) => frames.delete(id));
        const runFrame = () => {
            const callbacks = [...frames.values()];
            frames.clear();
            callbacks.forEach(callback => callback());
        };
        const wrapper = mount(ChatController);
        const body = wrapper.get('.chat-body');
        let scrollHeight = 500;
        let scrollTop = 0;
        Object.defineProperties(body.element, {
            clientHeight: { value: 200 },
            scrollHeight: { get: () => scrollHeight },
            scrollTop: {
                get: () => scrollTop,
                set: (value) => { scrollTop = Math.min(value, scrollHeight - 200); }
            }
        });
        await wrapper.vm.$nextTick();
        runFrame();
        expect(scrollTop).toBe(300);

        scrollHeight = 800;
        onResize();
        // The automatic scroll event can arrive after another chunk expands the reply.
        await body.trigger('scroll');
        expect(wrapper.find('.jump-to-latest').exists()).toBe(false);
        runFrame();
        expect(scrollTop).toBe(600);

        scrollHeight = 900;
        onResize();
        body.element.scrollTop = 450;
        await body.trigger('scroll');
        expect(wrapper.get('.jump-to-latest').text()).toBe('回到最新');
        scrollHeight = 1000;
        onResize();
        runFrame();
        expect(scrollTop).toBe(450);

        await wrapper.get('.jump-to-latest').trigger('click');
        expect(scrollTop).toBe(800);
        expect(wrapper.find('.jump-to-latest').exists()).toBe(false);
        scrollHeight = 1200;
        onResize();
        await body.trigger('scroll');
        runFrame();
        expect(scrollTop).toBe(1000);

        body.element.scrollTop = 900;
        await body.trigger('scroll');
        expect(wrapper.find('.jump-to-latest').exists()).toBe(true);
        body.element.scrollTop = 1000;
        await body.trigger('scroll');
        expect(wrapper.find('.jump-to-latest').exists()).toBe(false);
    });

    it('keeps the fixed footer notice while the final reply is syncing', () => {
        mockStore.chatting = true;
        mockStore.chatPreviewSettled = true;
        mockStore.visibleMessages = [{
            id: 'assistant-3',
            role: 'assistant',
            messageType: 'text',
            content: '已经稳定的回复',
            previewText: '已经稳定的回复',
            streaming: true
        }];

        const wrapper = mount(ChatController, {
            global: {
                stubs: {
                    'UiButton': { template: '<button><slot /></button>' },
                    'UiInput': { template: '<textarea />' },
                    'UiIcon': { template: '<i><slot /></i>' },
                    'UiSkeleton': { template: '<div class="skeleton"></div>' }
                }
            }
        });

        expect(wrapper.get('.footer-hint').text()).toBe('AI 也可能出错，请核查重要信息');
        expect(wrapper.find('.streaming-renderer').attributes('data-streaming')).toBe('true');
    });

    it('shows the pending question above the composer and keeps only text in the transcript', () => {
        mockStore.hasPendingInteractiveForm = true;
        mockStore.visibleMessages = [{
            id: 'assistant-form-1',
            role: 'assistant',
            messageType: 'interactive_form',
            content: '请补充信息',
            payload: {
                formId: 'form-1',
                questions: [{ id: 'q1', label: '目标读者', type: 'single_choice', options: [{ label: '开发者', value: 'dev' }] }]
            },
            streaming: false
        }];

        const wrapper = mount(ChatController, {
            global: {
                stubs: {
                    'UiButton': { template: '<button><slot /></button>' },
                    'UiInput': { template: '<textarea />' },
                    'UiIcon': { template: '<i><slot /></i>' },
                    'UiSkeleton': { template: '<div class="skeleton"></div>' }
                }
            }
        });

        expect(wrapper.find('.chat-footer .interactive-form-card').exists()).toBe(true);
        expect(wrapper.find('.chat-body .interactive-form-card').exists()).toBe(false);
        expect(wrapper.find('.streaming-renderer').exists()).toBe(false);
        expect(wrapper.get('.chat-body .rich-text-viewer').text()).toBe('请补充信息');
    });

    it('keeps the writing controls inside the composer with no manual web search or automatic submission', async () => {
        mockStore.sessionId = 12;
        mockStore.messageDraft = '帮我润色';
        const wrapper = mount(ChatController, { attachTo: document.body });
        const composer = wrapper.get('.message-composer');
        expect(wrapper.find('.chat-footer details').exists()).toBe(false);
        expect(composer.get('.permission-trigger').text()).toContain('由我确认');
        await composer.get('.writing-starters-trigger').trigger('click');
        expect(document.querySelector('.writing-starters-menu').textContent).not.toContain('网页搜索');
        expect(document.querySelector('.writing-starters-menu').textContent).toContain('添加项目资料');
        wrapper.getComponent(WritingPermissionPicker).vm.$emit('select', 'full-access');
        await flushPromises();
        expect(composer.get('textarea').element.value).toBe('帮我润色');
        expect(mockStore.selectPermission).toHaveBeenCalledWith('full-access');
        expect(mockStore.submitMessageDraft).not.toHaveBeenCalled();
    });

    it('keeps edit and branch controls with their messages and shows a compact duration', async () => {
        mockStore.visibleMessages = [
            { id: 1, serverId: 11, role: 'user', content: 'hi', messageType: 'text' },
            { id: 2, serverId: 22, role: 'assistant', content: '你好', messageType: 'text',
                activity: { durationMs: 4035, items: [{ id: 1, title: '准备', status: 'completed' }] } }
        ];
        mockStore.editableTail = { messageId: 11, replyId: 22, canRestore: true };
        mockStore.branchFromAnswer = vi.fn();
        const wrapper = mount(ChatController);
        expect(wrapper.get('.activity-summary').text()).toBe('用时 4 秒');
        const reply = wrapper.get('.msg-assistant .reply-actions');
        expect(reply.find('[aria-label="复制回复"]').exists()).toBe(true);
        await reply.get('[aria-label="新建分支"]').trigger('click');
        expect(mockStore.branchFromAnswer).toHaveBeenCalledWith(mockStore.visibleMessages[1]);
        const actions = wrapper.get('.msg-user .reply-actions');
        expect(actions.find('[aria-label="恢复上一版"]').exists()).toBe(true);
        await actions.get('[aria-label="编辑"]').trigger('click');
        const form = wrapper.get('.msg-user .message-edit-form');
        expect(form.get('textarea').element.value).toBe('hi');
        expect(form.text()).toBe('取消发送');
        expect(wrapper.find('.msg-user .msg-bubble').exists()).toBe(false);
        expect(wrapper.find('.user-actions').exists()).toBe(false);
    });

    it('only sends a changed question for an answered turn and restores the original on cancel', async () => {
        mockStore.visibleMessages = [
            { id: 11, role: 'user', messageType: 'text', content: '原问题' },
            { id: 22, role: 'assistant', messageType: 'text', content: '原回复' }
        ];
        mockStore.editableTail = { messageId: 11, replyId: 22 };
        mockStore.editAndResend = vi.fn();
        const wrapper = mount(ChatController);
        await wrapper.get('.edit-question').trigger('click');
        const form = wrapper.get('.message-edit-form');
        const field = form.get('textarea');
        const submit = form.get('button[type="submit"]');
        expect(submit.element.disabled).toBe(true);
        await field.setValue(' 原问题 ');
        expect(submit.element.disabled).toBe(true);
        await field.trigger('keydown', { key: 'Enter' });
        await field.setValue('  ');
        expect(submit.element.disabled).toBe(true);
        await field.setValue('新问题');
        expect(submit.element.disabled).toBe(false);
        await form.get('button[type="button"]').trigger('click');
        expect(mockStore.editAndResend).not.toHaveBeenCalled();
        expect(wrapper.get('.msg-user .question').text()).toBe('原问题');
        expect(wrapper.find('.user-actions').exists()).toBe(true);
    });

    it('keeps a growing edit form in view while a long reply is below it', async () => {
        let onResize;
        vi.stubGlobal('ResizeObserver', class {
            constructor(callback) { onResize = callback; }
            observe() {}
            disconnect() {}
        });
        mockStore.visibleMessages = [
            { id: 11, role: 'user', messageType: 'text', content: '原问题' },
            { id: 22, role: 'assistant', messageType: 'text', content: '长回复' }
        ];
        mockStore.editableTail = { messageId: 11, replyId: 22 };
        const wrapper = mount(ChatController);
        await wrapper.get('.edit-question').trigger('click');
        const form = wrapper.get('.message-edit-form');
        form.element.scrollIntoView = vi.fn();
        const body = wrapper.get('.chat-body').element;
        Object.defineProperty(body, 'scrollHeight', { value: 900 });
        await form.get('textarea').setValue('一行\n'.repeat(9));
        onResize();
        await new Promise(requestAnimationFrame);
        expect(form.element.scrollIntoView).toHaveBeenCalledWith({ block: 'nearest' });
        expect(body.scrollTop).toBe(0);
    });

    it('keeps file attachments separate from the message and its length limit', async () => {
        mockStore.sessionId = 12;
        mockStore.messageDraft = '文'.repeat(2000);
        const wrapper = mount(ChatController);
        const input = wrapper.get('input[type=file]');
        const file = new File(['项目内容'], 'notes.md');
        Object.defineProperty(input.element, 'files', { value: [file] });
        await input.trigger('change');
        expect(mockStore.messageDraft).toBe('文'.repeat(2000));
        expect(mockStore.setProjectFiles).toHaveBeenCalledWith([file]);
    });

    it('copies the original question, shows its time and handles keyboard editing without submitting IME input', async () => {
        const writeText = vi.fn().mockResolvedValue(undefined);
        vi.stubGlobal('navigator', { clipboard: { writeText } });
        mockStore.visibleMessages = [{ id: 1, serverId: 11, role: 'user', messageType: 'text',
            content: '**原文**', createTime: '2026-12-01 09:08:00' }];
        mockStore.editableTail = { messageId: 11 };
        mockStore.editAndResend = vi.fn().mockResolvedValue(true);
        const wrapper = mount(ChatController, { attachTo: document.body });
        expect(wrapper.get('time').text()).toBe('9:08');
        await wrapper.get('[aria-label="复制消息"]').trigger('click');
        expect(writeText).toHaveBeenCalledWith('**原文**');
        await wrapper.get('.edit-question').trigger('click');
        const edit = wrapper.get('[aria-label="编辑消息"]');
        expect(document.activeElement).toBe(edit.element);
        await edit.setValue('新问题');
        await edit.trigger('keydown', { key: 'Enter', isComposing: true });
        await edit.trigger('keydown', { key: 'Enter', shiftKey: true });
        expect(mockStore.editAndResend).not.toHaveBeenCalled();
        await edit.trigger('keydown', { key: 'Escape' });
        expect(document.activeElement).toBe(wrapper.get('.edit-question').element);
        await wrapper.get('.edit-question').trigger('click');
        const next = wrapper.get('[aria-label="编辑消息"]');
        expect(next.element.value).toBe('**原文**');
        await next.setValue('新问题');
        await next.trigger('keydown', { key: 'Enter' });
        await flushPromises();
        expect(mockStore.editAndResend).toHaveBeenCalledExactlyOnceWith(11, '新问题');
        expect(wrapper.find('.message-edit-form').exists()).toBe(false);
    });

    it('offers copy without a misleading edit action for a protected turn', () => {
        mockStore.visibleMessages = [
            { id: 4, role: 'user', messageType: 'text', content: '问题' },
            { id: 5, role: 'assistant', messageType: 'tool_approval', content: '提议' }
        ];
        const wrapper = mount(ChatController);
        expect(wrapper.find('[aria-label="复制消息"]').exists()).toBe(true);
        expect(wrapper.find('.edit-question').exists()).toBe(false);
    });

    it('shows only the spinner while resending and leaves the edit ready to retry on failure', async () => {
        const request = Promise.withResolvers();
        mockStore.visibleMessages = [{ id: 11, role: 'user', messageType: 'text', content: '原问题' }];
        mockStore.editableTail = { messageId: 11, replyId: null };
        mockStore.editAndResend = vi.fn().mockReturnValue(request.promise);
        const wrapper = mount(ChatController);
        await wrapper.get('.edit-question').trigger('click');
        const form = wrapper.get('.message-edit-form');
        const field = form.get('textarea');
        const send = form.get('[type="submit"]');
        await field.setValue('修改后的问题');
        await form.trigger('submit');
        expect(send.attributes('aria-label')).toBe('发送');
        expect(send.attributes('aria-busy')).toBe('true');
        expect(send.element.disabled).toBe(true);
        expect(send.find('.ui-spinner').exists()).toBe(true);
        expect(send.text()).toBe('');
        await field.trigger('keydown', { key: 'Enter' });
        expect(mockStore.editAndResend).toHaveBeenCalledExactlyOnceWith(11, '修改后的问题');
        request.resolve(false);
        await flushPromises();
        expect(field.element.value).toBe('修改后的问题');
        expect(send.text()).toBe('发送');
        expect(send.element.disabled).toBe(false);
    });

    it.each(['问题', '修改后的问题'])('retries a stopped question in place with "%s" and preserves the composer', async content => {
        mockStore.visibleMessages = [{ id: 'local', role: 'user', messageType: 'text', content: '问题' }];
        mockStore.editableTail = { messageId: 'local', replyId: null, requestId: 'original' };
        mockStore.messageDraft = '下一轮的草稿';
        mockStore.editAndResend = vi.fn().mockResolvedValue(true);
        mockStore.sendMessage = vi.fn();
        const wrapper = mount(ChatController);
        await wrapper.get('[aria-label="编辑"]').trigger('click');
        await wrapper.get('[aria-label="编辑消息"]').setValue(content);
        expect(wrapper.get('.message-edit-form button[type="submit"]').element.disabled).toBe(false);
        await wrapper.get('.message-edit-form').trigger('submit');
        expect(mockStore.editAndResend).toHaveBeenCalledExactlyOnceWith('local', content);
        expect(mockStore.sendMessage).not.toHaveBeenCalled();
        expect(mockStore.messageDraft).toBe('下一轮的草稿');
    });

    it.each(['', '尚未发送的补充'])('compares precise edits and preserves the composer on rejection (%s)', async draft => {
        mockStore.sessionId = 11;
        mockStore.messageDraft = draft;
        mockStore.latestUserEditableMessage = '修改第一句';
        const proposal = { ...selectArticle('precise_edit_draft', '精确修改'), sessionId: 11, approvalId: 'change',
            preciseEdit: { originalText: '接口超时。', replacement: '查询接口超时了。' } };
        mockStore.visibleMessages = [{ id: 12, role: 'assistant', messageType: 'tool_approval', payload: proposal }];
        mockStore.decideWorkspaceTool.mockResolvedValue(true);
        const wrapper = mount(ChatController, { attachTo: document.body });
        await flushPromises();
        expect(wrapper.findAll('.edit-comparison dd').map(field => field.text())).toEqual(['接口超时。', '查询接口超时了。']);
        await wrapper.get('.approval-actions button:first-child').trigger('click');
        await flushPromises();
        expect(mockStore.decideWorkspaceTool).toHaveBeenCalledWith(proposal, false, undefined, false);
        expect(wrapper.get('.message-composer textarea').element.value).toBe(draft || '修改第一句');
        expect(document.activeElement).toBe(wrapper.get('.message-composer textarea').element);
        expect(mockStore.submitMessageDraft).not.toHaveBeenCalled();
    });

    it('opens the writing menu from the keyboard and preserves draft text when applying a starter', async () => {
        mockStore.hasMessages = false;
        const wrapper = mount(ChatController, { attachTo: document.body });
        expect(wrapper.find('.permission-trigger').exists()).toBe(true);
        const input = wrapper.get('textarea');
        const trigger = wrapper.get('.writing-starters-trigger');
        await trigger.trigger('keydown', { key: 'ArrowDown' });

        const [ideas, angle] = document.querySelectorAll('.writing-starter');
        expect(trigger.attributes('aria-expanded')).toBe('true');
        await vi.waitFor(() => expect(document.activeElement).toBe(ideas));
        angle.click();
        await wrapper.vm.$nextTick();

        const { value, selectionStart, selectionEnd } = input.element;
        expect(value).toContain('切入点');
        expect(value.slice(selectionStart, selectionEnd)).toBe('写作主题');
        expect(document.activeElement).toBe(input.element);

        await input.setValue('我想写城市骑行。');
        await trigger.trigger('click');
        document.querySelectorAll('.writing-starter')[2].click();
        await wrapper.vm.$nextTick();

        expect(input.element.value).toMatch(/^我想写城市骑行。\n\n和我聊聊文章可以怎么展开/);
        expect(mockStore.submitMessageDraft).not.toHaveBeenCalled();
        expect(trigger.attributes('aria-expanded')).toBe('false');
    });

    it('inserts a line break at the selection with Ctrl+Enter and sends with Enter', async () => {
        const wrapper = mount(ChatController);
        expect(wrapper.get('.message-composer').find('[aria-label="模型和思考强度"]').exists()).toBe(true);
        const input = wrapper.get('textarea');

        await input.setValue('第一行，第二行');
        input.element.setSelectionRange(3, 4);
        await input.trigger('keydown', { key: 'Enter', ctrlKey: true });

        expect(input.element.value).toBe('第一行\n第二行');
        expect(input.element.selectionStart).toBe(4);
        expect(mockStore.submitMessageDraft).not.toHaveBeenCalled();

        mockStore.submitMessageDraft.mockImplementationOnce(() => {
            expect(mockStore.messageDraft).toBe('第一行\n第二行');
            mockStore.messageDraft = '';
        });
        await input.trigger('keydown', { key: 'Enter' });

        expect(mockStore.submitMessageDraft).toHaveBeenCalledOnce();
        expect(input.element.value).toBe('');
    });

    it.each([{ isComposing: true }, { keyCode: 229 }])('lets the input method handle Enter (%o)', async (options) => {
        const wrapper = mount(ChatController);
        const input = wrapper.get('textarea');
        await input.setValue('中文');

        const event = new KeyboardEvent('keydown', { key: 'Enter', cancelable: true, ...options });
        input.element.dispatchEvent(event);

        expect(event.defaultPrevented).toBe(false);
        expect(mockStore.submitMessageDraft).not.toHaveBeenCalled();
        expect(input.element.value).toBe('中文');
    });

    it('keeps textarea editable while assistant is replying', () => {
        mockStore.chatting = true;
        mockStore.latestUserEditableMessage = '';
        mockStore.visibleMessages = [];

        const wrapper = mount(ChatController, {
            global: {
                stubs: {
                    'UiButton': { template: '<button><slot /></button>' },
                    'UiInput': {
                        props: ['modelValue', 'disabled'],
                        template: '<textarea class="chat-input" :disabled="disabled"></textarea>'
                    },
                    'UiIcon': { template: '<i><slot /></i>' },
                    'UiSkeleton': { template: '<div class="skeleton"></div>' }
                }
            }
        });

        expect(wrapper.find('.chat-input').attributes('disabled')).toBeUndefined();
    });

    it('waits for stop confirmation before refilling the input', async () => {
        mockStore.chatting = true;
        mockStore.latestUserEditableMessage = '这条消息还没写完';
        mockStore.visibleMessages = [];

        const wrapper = mount(ChatController, {
            global: {
                stubs: {
                    'UiButton': {
                        props: ['text', 'loading', 'disabled'],
                        template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>'
                    },
                    'UiInput': {
                        props: ['modelValue', 'disabled'],
                        emits: ['update:modelValue'],
                        template: '<textarea class="chat-input" :disabled="disabled" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)"></textarea>'
                    },
                    'UiIcon': { template: '<i><slot /></i>' },
                    'UiSkeleton': { template: '<div class="skeleton"></div>' }
                }
            }
        });

        expect(wrapper.find('.send-btn').exists()).toBe(false);
        await wrapper.get('.interrupt-btn').trigger('click');

        expect(wrapper.find('.chat-input').element.value).toBe('');
        expect(mockStore.interruptChat).toHaveBeenCalled();
    });
});
