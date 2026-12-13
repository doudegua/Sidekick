import {createRouter, createWebHistory} from "vue-router";
import {unauthorized} from "@/net/index.js";

const router = createRouter({
    history: createWebHistory(import.meta.env.BASE_URL),
    routes: [
        {
            path: '/',
            name: 'welcome',
            component: () => import('@/views/WelcomeView.vue'),
            children: [
                {
                    path: '',
                    name: 'welcome-login',
                    component: () => import('@/views/welcome/LoginPage.vue'),
                }, {
                    path: 'register',
                    name: 'welcome-register',
                    component: () => import('@/views/welcome/RegisterPage.vue'),
                }, {
                    path: 'reset',
                    name: 'welcome-reset',
                    component: () => import('@/views/welcome/ResetPage.vue'),
                }
            ]
        }, {
            path: '/index',
            name: 'index',
            component: () => import('@/views/IndexView.vue'),
            /*
             * `/index` 自己不是页面，内容渲染在 IndexView 的 <router-view> 里。
             * 不 redirect 的话，登录后跳到 /index 会是"顶栏侧栏都在、中间空白"。
             *
             * 现在只有工作台一个子页面，所以默认页就是它；地址栏也会变成
             * /index/home，刷新、收藏、分享都有确定的地址。
             */
            redirect: '/index/home',
            children: [
                {
                    path: 'home',
                    name: 'home',
                    component: () => import('@/views/home/MainPage.vue'),
                }, {
                    path: 'task',
                    name: 'task',
                    component: () => import('@/views/task/TaskConsole.vue'),
                }, {
                    path: 'service',
                    name: 'service',
                    component: () => import('@/views/service/ServiceDesk.vue'),
                }, {
                    path: 'sales',
                    name: 'sales',
                    component: () => import('@/views/sales/SalesBoard.vue'),
                }
            ]
        }
    ]
})

router.beforeEach((to, from, next) => {
    const isUnauthorized = unauthorized();
    if(to.name?.startsWith('welcome-') && !isUnauthorized) {
        next('/index');
    } else if(to.fullPath.startsWith('/index') && isUnauthorized) {
        next('/');
    } else {
        next();
    }
})

export default router
