import taiga from '@taiga-ui/prettier-config';

export default {
    ...taiga,
    overrides: [
        ...taiga.overrides,
        {
            files: 'demo/**/*',
            options: {tabWidth: 2},
        },
        {
            files: '*.md',
            options: {
                proseWrap: 'preserve',
                plugins: [...taiga.plugins, 'prettier-plugin-taiga-mdast'],
            },
        },
    ],
};
