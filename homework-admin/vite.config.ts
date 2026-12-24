import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
export default defineConfig({ plugins: [vue()], base: './', build: { chunkSizeWarningLimit: 1200 }, server: { port: 19132, proxy: { '/api': 'http://127.0.0.1:19130' } } });
