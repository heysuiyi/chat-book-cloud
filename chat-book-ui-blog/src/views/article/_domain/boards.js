import { CATEGORY_ENUM as category, CATEGORY_NAMES } from '@/constants';

export const articleBoards = [
    {
        slug: 'software',
        title: '软件工程',
        tone: 'blue',
        categories: [category.BACKEND, category.FRONTEND, category.MYSQL, category.ALGORITHM]
    },
    {
        slug: 'everyday',
        title: CATEGORY_NAMES[category.EVERYDAY_OBJECTS],
        tone: 'green',
        categories: [category.EVERYDAY_OBJECTS]
    },
    {
        slug: 'thinking',
        title: CATEGORY_NAMES[category.THINKING],
        tone: 'purple',
        categories: [category.THINKING]
    },
    {
        slug: 'other',
        title: CATEGORY_NAMES[category.OTHER],
        tone: 'neutral',
        categories: [category.OTHER]
    }
];

export const boardLocation = (board) => ({
    name: 'CategoryArticles',
    params: { slug: board.slug }
});

export function boardForCategory(id) {
    if (id == null) return undefined;
    return articleBoards.find((board) => board.categories.includes(Number(id)));
}
