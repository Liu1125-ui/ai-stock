import type {App, Component} from 'vue'
import {
 ElAlert, ElButton, ElCard, ElCheckbox, ElConfigProvider, ElDescriptions, ElDescriptionsItem, ElDialog,
 ElForm, ElFormItem, ElInput, ElOption, ElOptionGroup, ElPagination, ElSegmented, ElSelect, ElTable,
 ElTableColumn, ElTag, vLoading,
} from 'element-plus'

/** 只注册模板实际使用的 Element Plus 组件，避免把整个组件库打进首屏入口。 */
export const elementComponents:Record<string,Component>={
 'el-alert':ElAlert,
 'el-button':ElButton,
 'el-card':ElCard,
 'el-checkbox':ElCheckbox,
 'el-config-provider':ElConfigProvider,
 'el-descriptions':ElDescriptions,
 'el-descriptions-item':ElDescriptionsItem,
 'el-dialog':ElDialog,
 'el-form':ElForm,
 'el-form-item':ElFormItem,
 'el-input':ElInput,
 'el-option':ElOption,
 'el-option-group':ElOptionGroup,
 'el-pagination':ElPagination,
 'el-segmented':ElSegmented,
 'el-select':ElSelect,
 'el-table':ElTable,
 'el-table-column':ElTableColumn,
 'el-tag':ElTag,
}

export function installElement(app:App){
 for(const [name,component] of Object.entries(elementComponents))app.component(name,component)
 app.directive('loading',vLoading)
}
