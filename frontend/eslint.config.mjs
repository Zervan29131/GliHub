import js from '@eslint/js'
import pluginVue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'

export default [
  {
    ignores: [
      'dist/**',
      'node_modules/**',
      'src/types/openapi.generated.ts',
      'src/types/auto-imports.d.ts',
      'tests/**'
    ]
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  ...pluginVue.configs['flat/essential'],
  {
    files: ['src/**/*.vue'],
    languageOptions: {
      parserOptions: {
        parser: tseslint.parser,
        extraFileExtensions: ['.vue']
      }
    }
  },
  {
    files: [
      'src/**/*.ts',
      'src/views/system/evaluate/index.vue',
      'src/views/ehs/vision/workbench.vue',
      'src/views/ehs/edge/index.vue',
      'src/views/ehs/kb/index.vue',
      'src/views/ehs/plugins/index.vue',
      'src/components/EhsAiCopilot/index.vue'
    ],
    rules: {
      '@typescript-eslint/no-explicit-any': 'error',
      '@typescript-eslint/ban-ts-comment': 'error',
      '@typescript-eslint/no-unused-vars': ['warn', { argsIgnorePattern: '^_' }],
      'no-undef': 'off',
      'vue/multi-word-component-names': 'off'
    }
  }
]
