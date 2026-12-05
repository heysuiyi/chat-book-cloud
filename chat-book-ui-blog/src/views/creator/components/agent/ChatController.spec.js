// @vitest-environment jsdom

import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import ChatController from './ChatController.vue';
import ProjectCandidateDialog from './ProjectCandidateDialog.vue';
import { resolveCompletedStreamingMessage } from '@/views/creator/_domain/agent-message.js';

const mockStore = vi.hoisted(() => ({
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
    sendMessage: vi.fn(),
    interruptChat: vi.fn(),
    submitInteractiveForm: vi.fn(),
    decideDraftTool: vi.fn(),
    importDraftToEditor: vi.fn(),
    cancelProjectCandidate: vi.fn()
}));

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
    beforeEach(() => {
        mockStore.sessionHeading = '';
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
        mockStore.sessionId = null;
        mockStore.sceneFooterHint = '继续讨论';
        mockStore.creatingSession = false;
        mockStore.interruptingChat = false;
        mockStore.chatPreviewSettled = false;
        mockStore.latestUserEditableMessage = '';
        mockStore.visibleMessages = [];
        vi.clearAllMocks();
    });

    it('shows the current session title without the old scene badge', () => {
        mockStore.sessionHeading = '城市骑行记录';
        const wrapper = mount(ChatController);

        expect(wrapper.get('.chat-toolbar h1').text()).toBe('城市骑行记录');
        expect(wrapper.get('.chat-toolbar').text()).not.toContain('讨论共创');
    });

    it.each(['CHAT', 'WRITING'])('shows the saved plan without standalone generation shortcuts in %s mode', (mode) => {
        mockStore.canGenerateFirstDraft = true;
        mockStore.sessionId = 11;
        mockStore.writingNotebook = { mode, planVersion: 3, plan: { outline: ['首节', '次节'] } };
        const wrapper = mount(ChatController);
        expect(wrapper.find('.chat-toolbar').exists()).toBe(false);
        expect(wrapper.get('.writing-plan summary').text()).toContain('写作计划');
        expect(wrapper.text()).not.toMatch(/生成大纲|更新大纲|按节生成首稿|按计划生成首稿/);
        expect(wrapper.get('.message-composer textarea').element.disabled).toBe(false);
    });

    it('asks for tool approval above the composer and forwards the confirmed action', async () => {
        mockStore.sessionId = 11;
        mockStore.decideDraftTool.mockResolvedValue(true);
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
        expect(mockStore.decideDraftTool).not.toHaveBeenCalled();
        const approve = panel.findAll('button').find(button => button.text() === '确认生成');
        await approve.trigger('click');
        await flushPromises();

        expect(mockStore.decideDraftTool).toHaveBeenCalledWith(proposal, true);
        expect(mockStore.importDraftToEditor).not.toHaveBeenCalled();
        expect(wrapper.find('.open-draft').exists()).toBe(false);
    });

    it('opens the editor as a separate action for the generated draft', async () => {
        mockStore.draft = { draftId: 24, versionNo: 1, content: '生成的正文' };
        const wrapper = mount(ChatController);

        await wrapper.get('.open-draft').trigger('click');

        expect(mockStore.importDraftToEditor).toHaveBeenCalledOnce();
        expect(mockStore.decideDraftTool).not.toHaveBeenCalled();
    });

    it('offers project evidence next to the composer when a draft and instruction are present', async () => {
        mockStore.writingNotebook = { mode: 'WRITING' };
        mockStore.draft = { draftId: 24, versionNo: 3 };
        const wrapper = mount(ChatController);
        const project = wrapper.findAll('button').find(item => item.text() === '项目资料');
        expect(project.element.disabled).toBe(true);
        await wrapper.get('textarea').setValue('按资料修订正文');
        expect(project.element.disabled).toBe(false);
    });

    it('uses the bound editing request from the final message and ignores a stale proposal', () => {
        mockStore.writingNotebook = { mode: 'WRITING' };
        mockStore.draft = { draftId: 24, versionNo: 3 };
        mockStore.sessionId = 11;
        const message = resolveCompletedStreamingMessage({}, {
            finalMessage: {
                id: 100, role: 'ASSISTANT', messageType: 'project_candidate', content: '请选择项目资料。',
                payload: '{"sessionId":11,"draftId":24,"baseVersionNo":3,"instruction":"按项目资料修订原稿"}'
            }
        }, '请选择项目资料。');
        mockStore.visibleMessages = [message];
        const active = mount(ChatController);
        expect(active.getComponent(ProjectCandidateDialog).props('instruction')).toBe('按项目资料修订原稿');
        expect(active.findAll('button').find(item => item.text() === '选择项目资料').element.disabled).toBe(false);
        active.unmount();

        mockStore.draft = { draftId: 24, versionNo: 4 };
        const stale = mount(ChatController);
        expect(stale.getComponent(ProjectCandidateDialog).props('suggested')).toBe(false);
        expect(stale.findAll('button').some(item => item.text() === '选择项目资料')).toBe(false);
        stale.unmount();

        mockStore.draft = { draftId: 24, versionNo: 3 };
        mockStore.sessionId = 12;
        const otherSession = mount(ChatController);
        expect(otherSession.getComponent(ProjectCandidateDialog).props('suggested')).toBe(false);
        otherSession.unmount();
    });

    it('offers first-draft confirmation only for the matching session and plan', () => {
        mockStore.sessionId = 11;
        mockStore.writingNotebook = { mode: 'CHAT', planVersion: 3, plan: { goal: '骑行', outline: ['路线'] } };
        mockStore.visibleMessages = [resolveCompletedStreamingMessage({}, {
            finalMessage: {
                id: 100, role: 'ASSISTANT', messageType: 'first_draft_proposal',
                payload: { sessionId: 11, planVersion: 3 }, content: '可按大纲生成首稿。'
            }
        })];
        const matches = () => {
            const wrapper = mount(ChatController);
            const found = wrapper.findAll('button').some(button => button.text() === '确认首稿');
            wrapper.unmount();
            return found;
        };

        expect(matches()).toBe(true);
        mockStore.writingNotebook.planVersion = 4;
        expect(matches()).toBe(false);
        mockStore.writingNotebook.planVersion = 3;
        mockStore.sessionId = 12;
        expect(matches()).toBe(false);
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
        wrapper.unmount();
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
        try {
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
        } finally {
            wrapper.unmount();
            vi.unstubAllGlobals();
        }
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

    it('keeps interactive form messages on the final card renderer', () => {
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

        expect(wrapper.find('.interactive-form-card').exists()).toBe(true);
        expect(wrapper.find('.streaming-renderer').exists()).toBe(false);
        expect(wrapper.find('.rich-text-viewer').exists()).toBe(false);
    });

    it('opens the writing menu from the keyboard and preserves draft text when applying a starter', async () => {
        mockStore.hasMessages = false;
        const wrapper = mount(ChatController, { attachTo: document.body });
        try {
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
            expect(mockStore.sendMessage).not.toHaveBeenCalled();
            expect(trigger.attributes('aria-expanded')).toBe('false');
        } finally {
            wrapper.unmount();
        }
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
        expect(mockStore.sendMessage).not.toHaveBeenCalled();

        await input.trigger('keydown', { key: 'Enter' });

        expect(mockStore.sendMessage).toHaveBeenCalledExactlyOnceWith('第一行\n第二行');
        expect(input.element.value).toBe('');
    });

    it.each([{ isComposing: true }, { keyCode: 229 }])('lets the input method handle Enter (%o)', async (options) => {
        const wrapper = mount(ChatController);
        const input = wrapper.get('textarea');
        await input.setValue('中文');

        const event = new KeyboardEvent('keydown', { key: 'Enter', cancelable: true, ...options });
        input.element.dispatchEvent(event);

        expect(event.defaultPrevented).toBe(false);
        expect(mockStore.sendMessage).not.toHaveBeenCalled();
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

    it('restores the last user message before interrupting', async () => {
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

        expect(wrapper.find('.chat-input').element.value).toBe('这条消息还没写完');
        expect(mockStore.interruptChat).toHaveBeenCalled();
    });
});
