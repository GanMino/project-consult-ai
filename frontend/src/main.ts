import { createApp } from 'vue';
import { createPinia } from 'pinia';
import ElementPlus from 'element-plus';
import 'element-plus/dist/index.css';
import '@/styles/tokens.css';
import '@/styles/element-sakuga.css';
import App from './App.vue';
import router from './router';
import { useUiStore } from './stores/ui';

const app = createApp(App);
const pinia = createPinia();

app.use(pinia);
useUiStore(pinia).init();
app.use(router);
app.use(ElementPlus);
app.mount('#app');
