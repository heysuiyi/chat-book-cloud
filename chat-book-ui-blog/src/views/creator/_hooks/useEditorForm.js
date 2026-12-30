import { ref } from 'vue';
import { ARTICLE_TYPE_ENUM } from '@/constants';

export function useEditorForm() {
    const publishDialogVisible = ref(false);

    const publishForm = ref({
        category: null,
        contentType: 0,
        authorTags: [],
        abstractText: '',
        articleType: ARTICLE_TYPE_ENUM.ORIGINAL,
        creationStatements: [],
        cover: ''
    });

    const authorTagOptions = ref([]);

    const setAuthorTags = (tags = []) => {
        const normalized = Array.isArray(tags) ? tags.filter(Boolean) : [];
        publishForm.value.authorTags = normalized;
        const existingNames = (authorTagOptions.value || []).map((item) => item.name);
        authorTagOptions.value = [...new Set([...existingNames, ...normalized])].map((name) => ({ id: name, name }));
    };

    const setAuthorTagOptions = (options = []) => {
        authorTagOptions.value = Array.isArray(options) ? options : [];
    };

    const mergeAuthorTagOptions = (tags = []) => {
        const nextNames = [...new Set([...(authorTagOptions.value || []).map((item) => item.name), ...tags])];
        authorTagOptions.value = nextNames.map((name) => ({ id: name, name }));
    };

    return {
        publishDialogVisible,
        publishForm,
        authorTagOptions,
        setAuthorTags,
        setAuthorTagOptions,
        mergeAuthorTagOptions
    };
}
