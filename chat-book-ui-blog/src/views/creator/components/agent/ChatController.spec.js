// @vitest-environment jsdom

import { mount } from '@vue/test-utils';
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
    createDraftFromSession: vi.fn(),
    submitInteractiveForm: vi.fn(),
    cancelProjectCandidate: vi.fn()
}));

vi.mock('./ModelPicker.vue', () => ({
    default: { template: '<button type="button" aria-label="模型和思考强度" />' }
}));

vi.mock('@/store/agentStudio.js', () => ({
    useAgentStudioStore: () => mockStore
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

    it('offers first-draft generation for an untitled session only after plan confirmation', () => {
        mockStore.hasMessages = false;
        const empty = mount(ChatController);
        expect(empty.find('.chat-toolbar').exists()).toBe(false);

        mockStore.hasMessages = true;
        expect(mount(ChatController).find('.primary-action-btn').exists()).toBe(false);

        mockStore.canGenerateFirstDraft = true;
        const untitled = mount(ChatController);
        expect(untitled.find('.chat-toolbar h1').exists()).toBe(false);
        expect(untitled.get('.primary-action-btn').text()).toBe('按计划生成首稿');
    });

    it('starts sectional generation only when the confirmed plan has an outline', async () => {
        mockStore.canGenerateFirstDraft = true;
        mockStore.writingNotebook = { mode: 'WRITING', planVersion: 3, plan: { outline: ['首节', '次节'] } };
        const wrapper = mount(ChatController);
        const sectional = wrapper.findAll('button').find(button => button.text() === '按节生成首稿');
        await sectional.trigger('click');
        await wrapper.get('.primary-action-btn').trigger('click');
        expect(mockStore.createDraftFromSession.mock.calls).toEqual([['SECTIONAL'], []]);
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
