import parser from '@typescript-eslint/parser';
import hooks from 'eslint-plugin-react-hooks';
import a11y from 'eslint-plugin-jsx-a11y';

export default [{
  files: ['src/**/*.tsx'],
  languageOptions: { parser, parserOptions: { ecmaFeatures: { jsx: true } } },
  plugins: { 'react-hooks': hooks, 'jsx-a11y': a11y },
  rules: {
    'react-hooks/rules-of-hooks': 'error',
    'jsx-a11y/alt-text': 'error',
    'jsx-a11y/aria-props': 'error',
    'jsx-a11y/aria-role': 'error',
    'jsx-a11y/tabindex-no-positive': 'error',
  },
}];
