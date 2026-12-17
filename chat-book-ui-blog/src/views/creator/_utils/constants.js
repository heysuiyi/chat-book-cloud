export const ARTICLE_STATUS = {
    DRAFT: 0,
    PENDING_REVIEW: 1,
    PUBLISHED: 2,
    UNPUBLISHED: 3
};

export const SAVE_STATE_ENUM = {
    DIRTY: 'dirty',
    SAVING: 'saving',
    SAVED: 'saved',
    ERROR: 'error'
};

export const SAVE_STATE_TEXT_MAP = {
    [SAVE_STATE_ENUM.DIRTY]: '待保存',
    [SAVE_STATE_ENUM.SAVING]: '保存中…',
    [SAVE_STATE_ENUM.SAVED]: '已保存',
    [SAVE_STATE_ENUM.ERROR]: '保存失败'
};

export const EDITOR_CONFIG = {
    AUTOSAVE_DELAY_MS: 2000
};
