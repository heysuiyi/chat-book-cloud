// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import Text from './Text.vue';
import { getModerationRevisionBase, publishArticle, saveDraftArticle, submitModerationRevision } from '@/views/article/_domain/article.js';
import { AGENT_RUNTIME_COMMAND } from '@/views/creator/_domain/stream-constants.js';

const {
    mockRouter,
    mockLoadAgentDraftImport,
    mockClearAgentDraftImport,
    mockSocketSend,
    mockSocketClose,
    mockRoute,
    mockSetContent,
    mockEditorRef
} = vi.hoisted(() => ({
    mockRouter: {
        push: vi.fn(),
        replace: vi.fn()
    },
    mockLoadAgentDraftImport: vi.fn(() => null),
    mockClearAgentDraftImport: vi.fn(),
    mockSocketSend: vi.fn(() => true),
    mockSocketClose: vi.fn(),
    mockRoute: { params: { id: null }, query: {} },
    mockSetContent: vi.fn(),
    mockEditorRef: {
        __v_isRef: true,
        value: {
            getHTML: () => '',
            destroy: vi.fn(),
            commands: { setContent: vi.fn() },
            storage: { characterCount: { characters: () => 0 } },
            setEditable: vi.fn()
        }
    }
}));

mockEditorRef.value.commands.setContent = mockSetContent;

// Mocks
vi.mock('vue-router', () => ({
    useRoute: () => mockRoute,
    useRouter: () => mockRouter,
    onBeforeRouteLeave: vi.fn(),
    onBeforeRouteUpdate: vi.fn(),
    createRouter: () => ({
        push: vi.fn(),
        replace: vi.fn(),
        beforeEach: vi.fn(),
        afterEach: vi.fn(),
        currentRoute: { value: { name: 'Write' } },
        isReady: () => Promise.resolve()
    }),
    createWebHistory: vi.fn()
}));

vi.mock('@/utils/websocket.js', () => ({
    default: class SocketService {
        onOpen() {}
        onClose() {}
        onError() {}
        on() {}
        connect() {}
        send(type, data) { return mockSocketSend(type, data); }
        sendWithAck() { return Promise.resolve({}); }
        isConnected() { return true; }
        close() { mockSocketClose(); }
    },
    formatWsUrl: () => 'ws://localhost'
}));

vi.mock('@/views/article/_domain/article.js', () => ({
    getModerationRevisionBase: vi.fn(),
    submitModerationRevision: vi.fn(),
    publishArticle: vi.fn(),
    saveDraftArticle: vi.fn(),
    uploadFile: vi.fn()
}));

vi.mock('@/views/creator/_domain/agent.js', () => ({
    buildStreamingDraftPreview: vi.fn(() => null),
    loadAgentDraftImport: mockLoadAgentDraftImport,
    clearAgentDraftImport: mockClearAgentDraftImport,
    extractArticleSummary: vi.fn(() => Promise.resolve({ summary: 'AI 摘要' }))
}));

vi.mock('@/utils/feedback.js', () => ({
    confirmAction: vi.fn(),
    notify: { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
}));
vi.mock('@/components/ui/UiOverlay.vue', () => ({ default: { template: '<div><slot /></div>' } }));

vi.mock('@tiptap/vue-3', () => ({
    useEditor: () => mockEditorRef,
    EditorContent: { template: '<div></div>' }
}));

// Mock custom components
vi.mock('@/views/creator/components/CreativeHeader.vue', () => ({ default: { template: '<header><slot name="actions" /></header>' } }));
vi.mock('@/views/creator/components/TiptapToolbar.vue', () => ({ default: { template: '<div></div>' } }));
vi.mock('@/views/creator/components/EditorAiPanel.vue', () => ({ default: { template: '<div class="editor-ai-panel"></div>' } }));
vi.mock('@/views/creator/components/PublishDialog.vue', () => ({ default: { template: '<div class="publish-dialog"></div>' } }));
vi.mock('@/views/article/components/ArticleToc.vue', () => ({ default: { template: '<div></div>' } }));
vi.mock('@/components/common/rich-text/RichTextEditor.vue', () => ({ default: { template: '<div class="rich-text-editor"></div>' } }));
vi.mock('@/views/article/_domain/tag.js', () => ({
    getHotAuthorTags: vi.fn(() => Promise.resolve([])),
    searchAuthorTags: vi.fn(() => Promise.resolve([]))
}));

it('loads a revision in the existing editor and submits it without using normal draft or publish APIs', async () => {
    vi.clearAllMocks();
    mockRoute.params = { id: '10', moderationId: '8' };
    getModerationRevisionBase.mockResolvedValue({ title: '上次稿件', summary: '原摘要', content: '**原正文**', contentFormat: 'MARKDOWN' });
    submitModerationRevision.mockResolvedValue(null);
    const wrapper = mount(Text, { props: { revisionMode: true } });
    try {
        await flushPromises();
        expect(getModerationRevisionBase).toHaveBeenCalledWith(10, 8);
        expect(wrapper.get('.title-input').element.value).toBe('上次稿件');
        expect(mockSetContent).toHaveBeenCalledWith(expect.stringContaining('<strong>原正文</strong>'), false);
        expect(wrapper.find('button[aria-label="保存草稿"]').exists()).toBe(false);
        expect(wrapper.find('button[aria-label="发布文章"]').exists()).toBe(false);
        await wrapper.get('.title-input').setValue('修订标题');
        await wrapper.get('button[aria-label="提交修订审核"]').trigger('click');
        await wrapper.get('.revision-submit-form textarea').setValue('补充来源');
        await wrapper.get('.revision-submit-form').trigger('submit');
        await flushPromises();
        expect(submitModerationRevision).toHaveBeenCalledExactlyOnceWith(10, 8, {
            title: '修订标题', summary: '原摘要', content: '**原正文**', contentFormat: 'MARKDOWN', reason: '补充来源'
        });
        expect(mockRouter.push).toHaveBeenCalledWith({ name: 'Profile', query: { tab: 'articles' } });
        expect(mockSocketSend).not.toHaveBeenCalled();
        expect(saveDraftArticle).not.toHaveBeenCalled();
        expect(publishArticle).not.toHaveBeenCalled();
    } finally {
        wrapper.unmount();
        mockRoute.params = { id: null };
    }
});

describe('Text.vue Three-Column Layout', () => {
    let wrapper;

    beforeEach(() => {
        vi.clearAllMocks();
        window.localStorage.clear();
        window.sessionStorage.clear();
        // Reset window innerWidth
        Object.defineProperty(window, 'innerWidth', { writable: true, configurable: true, value: 1200 });
        wrapper = mount(Text);
    });

    it('Status 1: Left open, Right closed -> L 20%, Content 80%', async () => {
        // Initial state is left open, right closed
        const left = wrapper.find('.layout-left');
        const content = wrapper.find('.layout-content');
        const right = wrapper.find('.layout-right');

        expect(left.isVisible()).toBe(true);
        expect(right.isVisible()).toBe(false);
        expect(left.element.style.width).toBe('20%');
        expect(content.element.style.width).toBe('80%');
    });

    it('Status 2: Left closed, Right closed -> Content 100%', async () => {
        // Close left
        await wrapper.vm.toggleLeft();
        
        const left = wrapper.find('.layout-left');
        const content = wrapper.find('.layout-content');
        const right = wrapper.find('.layout-right');

        expect(left.isVisible()).toBe(false);
        expect(right.isVisible()).toBe(false);
        expect(content.element.style.width).toBe('100%');
    });

    it('Status 3: Left closed, Right open -> R 20%, Content 80%', async () => {
        // Close left, open right
        await wrapper.vm.toggleLeft();
        await wrapper.vm.toggleRight();

        const left = wrapper.find('.layout-left');
        const content = wrapper.find('.layout-content');
        const right = wrapper.find('.layout-right');

        expect(left.isVisible()).toBe(false);
        expect(right.isVisible()).toBe(true);
        expect(right.element.style.width).toBe('20%');
        expect(content.element.style.width).toBe('80%');
    });

    it('Status 4: Left open, Right open -> L 20%, R 20%, Content 60%', async () => {
        // Open right (left is already open initially)
        await wrapper.vm.toggleRight();

        const left = wrapper.find('.layout-left');
        const content = wrapper.find('.layout-content');
        const right = wrapper.find('.layout-right');

        expect(left.isVisible()).toBe(true);
        expect(right.isVisible()).toBe(true);
        expect(left.element.style.width).toBe('20%');
        expect(right.element.style.width).toBe('20%');
        expect(content.element.style.width).toBe('60%');
    });

    it('Responsive: <= 768px forces right to be closed and disabled', async () => {
        // Simulate mobile
        Object.defineProperty(window, 'innerWidth', { writable: true, configurable: true, value: 500 });
        window.dispatchEvent(new Event('resize'));
        
        await wrapper.vm.$nextTick();

        // Right should be closed
        expect(wrapper.vm.layoutState.rightOpen).toBe(false);
        expect(wrapper.vm.layoutState.isMobile).toBe(true);

        // Trying to open right should do nothing
        await wrapper.vm.toggleRight();
        expect(wrapper.vm.layoutState.rightOpen).toBe(false);
    });

    it('imports agent draft without requiring local userInfo', async () => {
        wrapper.unmount();
        mockLoadAgentDraftImport.mockReturnValue({
            title: 'Agent 首稿',
            content: '<p>导入内容</p>',
            abstractText: '摘要'
        });

        wrapper = mount(Text);
        await flushPromises();

        expect(mockLoadAgentDraftImport).toHaveBeenCalled();
        expect(mockClearAgentDraftImport).toHaveBeenCalledTimes(1);
        expect(mockSetContent).toHaveBeenCalledWith('<p>导入内容</p>', false);
    });

});
