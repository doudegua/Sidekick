<script setup>
import {get, logout} from "@/net/index.js";
import BrandLogo from "@/components/BrandLogo.vue";
import router from "@/router/index.js";
import {useStore} from "@/store";
import {useRoute} from "vue-router";
import {ChatDotRound, Headset, Moon, Odometer, Sunny, TrendCharts, Unlock} from "@element-plus/icons-vue";
import {defaultAvatar} from "@/constants/index.js";
import {useDark} from "@vueuse/core";

const store = useStore();
const isDark = useDark();
const route = useRoute();

/*
 * 顶栏要显示当前用户，头像是从 profile 里取的。
 * 这两个请求失败时页面照常显示（store 里有空初值），只是用户名/头像是空的，
 * 不影响布局 —— 别为了它们把整页挡住。
 */
get('/api/user/info', (data) => {
  store.user = data;
})

get('/api/user/profile', (data) => {
  store.profile = data
  if (data.avatar) {
    store.profile.avatarUrl = `/api/image/${data.avatar}`
  }
})

function userLogout() {
  // logout() 内部先清本地登录态，再通知服务端，失败也照样跳走
  logout(() => router.push("/"));
}
</script>

<template>
  <div class="main-content">
    <el-container style="height: 100%">
      <el-header class="main-content-header">
        <div style="flex: 1">
          <BrandLogo/>
        </div>
        <div style="flex: 1" class="user-info">
          <div class="theme-switch" title="切换深色/浅色模式">
            <el-icon :class="{active: !isDark}"><Sunny/></el-icon>
            <el-switch v-model="isDark" aria-label="切换深色或浅色模式"/>
            <el-icon :class="{active: isDark}"><Moon/></el-icon>
          </div>
          <el-divider class="user-divider" direction="vertical"/>
          <div class="profile">
            <div>{{store.user.username}}</div>
            <div>{{store.user.email}}</div>
          </div>
          <el-dropdown :show-arrow="false" popper-class="light-card-popper">
            <el-avatar :src="store.profile.avatarUrl || defaultAvatar"/>
            <template #dropdown>
              <el-dropdown-item @click="userLogout" divided>
                <el-icon><Unlock/></el-icon>
                退出登录
              </el-dropdown-item>
            </template>
          </el-dropdown>
        </div>
      </el-header>
      <el-container>
        <el-aside width="230px">
          <el-scrollbar style="height: calc(100vh - 55px)">
            <el-menu
                router
                :default-active="route.path"
                style="min-height: calc(100vh - 55px)">
              <el-menu-item index="/index/home">
                <template #title>
                  <el-icon><Odometer/></el-icon>
                  <span><b>工作台</b></span>
                </template>
              </el-menu-item>
              <el-menu-item index="/index/service">
                <template #title>
                  <el-icon><Headset/></el-icon>
                  <span><b>客服工作台</b></span>
                </template>
              </el-menu-item>
              <el-menu-item index="/index/task">
                <template #title>
                  <el-icon><ChatDotRound/></el-icon>
                  <span><b>任务台</b></span>
                </template>
              </el-menu-item>
              <el-menu-item index="/index/sales">
                <template #title>
                  <el-icon><TrendCharts/></el-icon>
                  <span><b>经营看板</b></span>
                </template>
              </el-menu-item>
            </el-menu>
          </el-scrollbar>
        </el-aside>
        <el-main class="main-content-page">
          <el-scrollbar style="height: calc(100vh - 55px)">
            <router-view/>
          </el-scrollbar>
        </el-main>
      </el-container>
    </el-container>
  </div>
</template>


<style lang="less" scoped>
.main-content-page{
  padding: 0;
  background: #f7f8fa;
}

:global(html.dark .main-content-page){
  background: #242628;
}

.main-content{
  height: 100vh;
  width: 100vw;
}

:deep(.el-menu-item),
:deep(.el-sub-menu__title) {
  position: relative;
  isolation: isolate;
}

:deep(.el-menu-item:hover),
:deep(.el-menu-item.is-active),
:deep(.el-sub-menu__title:hover) {
  background-color: transparent;
}

:deep(.el-menu-item:hover::before),
:deep(.el-menu-item.is-active::before),
:deep(.el-sub-menu__title:hover::before) {
  content: "";
  position: absolute;
  inset: 5px 10px;
  z-index: -1;
  border-radius: var(--el-border-radius-base);
  background-color: var(--el-menu-hover-bg-color);
}

.main-content-header{
  border-bottom: solid 1px var(--el-border-color);
  height: 55px;
  display: flex;
  align-items: center;
  box-sizing: border-box;
  .brand-logo{
    height: 32px;
  }
  .user-info{
    height: 100%;
    display: flex;
    justify-content: flex-end;
    align-items: center;

    .theme-switch {
      display: flex;
      align-items: center;
      gap: 6px;
      color: var(--el-text-color-placeholder);

      .el-icon {
        transition: color var(--el-transition-duration-fast);

        &.active {
          color: var(--el-color-primary);
        }
      }
    }

    .user-divider {
      height: calc(100% - 16px);
      margin: 8px 16px;
    }

    .el-avatar:hover{
      cursor: pointer;
    }

    .profile{
      text-align: right;
      margin-right: 20px;
      :first-child{
        font-size: 18px;
        font-weight: bold;
      }
      :last-child{
        font-size: 10px;
        color: gray;
      }
    }
  }
}
</style>
