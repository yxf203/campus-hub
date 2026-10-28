import { createApp } from "vue";
import { createPinia } from "pinia";
import { ElInput, ElButton } from "element-plus";
import "element-plus/es/components/input/style/css";
import "element-plus/es/components/button/style/css";
import "element-plus/es/components/message-box/style/css";
import "./shared/styles/tokens.css";
import App from "./App.vue";
import { router } from "./app/router";
createApp(App)
  .use(createPinia())
  .use(router)
  .component("ElInput", ElInput)
  .component("ElButton", ElButton)
  .mount("#app");
