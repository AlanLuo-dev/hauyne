import {ChangeDetectionStrategy, Component, computed, inject, EventEmitter, Input, OnDestroy, OnInit, Output} from '@angular/core';
import {DictItemService} from "../dict-item.service";
import {NzMessageService} from "ng-zorro-antd/message";
import {NzDrawerComponent, NzDrawerContentDirective} from "ng-zorro-antd/drawer";
import {
    NzCellAlignDirective,
    NzCellFixedDirective,
    NzTableCellDirective,
    NzTableComponent,
    NzTableQueryParams,
    NzTbodyComponent,
    NzTdAddOnComponent,
    NzThAddOnComponent,
    NzTheadComponent,
    NzThMeasureDirective,
    NzThSelectionComponent,
    NzTrDirective
} from "ng-zorro-antd/table";

import {NzButtonComponent} from "ng-zorro-antd/button";
import {NzIconDirective} from "ng-zorro-antd/icon";
import {NzPopconfirmDirective} from "ng-zorro-antd/popconfirm";
import {NzSwitchComponent} from "ng-zorro-antd/switch";
import {NzTooltipDirective} from "ng-zorro-antd/tooltip";
import {FormsModule} from "@angular/forms";
import {NzInputDirective} from "ng-zorro-antd/input";
import {NzRadioComponent, NzRadioGroupComponent} from "ng-zorro-antd/radio";
import {NzModalService} from "ng-zorro-antd/modal";
import {DictItemEditFormComponent} from "../dict-item-edit-form/dict-item-edit-form.component";
import {AuditInfo} from "../../../../../common/audit-info";
import {CdkDrag, CdkDragHandle, CdkDragDrop, CdkDropList, moveItemInArray} from "@angular/cdk/drag-drop";
import {AuthorityDirective} from "../../../../../directives/authority.directive";
import {finalize, Observable, Subscription} from "rxjs";
import {Store} from "@ngrx/store";
import {selectAuthorities} from "../../../../../store/auth/auth.selector";
import {NzDropdownModule} from "ng-zorro-antd/dropdown";
import {MatIcon} from "@angular/material/icon";
import {EnumOption} from "../../../../../common/enum-option";

export interface DictItem extends AuditInfo {
    id: number,
    dictItemCode: string,
    dictItemName: string,
    description: string;
    enabled: boolean;
    builtin: EnumOption<boolean>;
    icon: string;
    sort: number;
    remark: string;
    switchLoading: boolean;
}

@Component({
    selector: 'app-dict-item-list',
    templateUrl: './dict-item-list.component.html',
    styleUrls: ['dict-item-list.component.less'],
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [
        NzDrawerComponent,
        NzDropdownModule,
        NzTableComponent,
        NzCellFixedDirective,
        NzTableCellDirective,
        NzThAddOnComponent,
        NzThMeasureDirective,
        NzThSelectionComponent,
        NzTheadComponent,
        NzTrDirective,
        NzButtonComponent,
        NzIconDirective,
        NzPopconfirmDirective,
        NzSwitchComponent,
        NzTbodyComponent,
        NzTdAddOnComponent,
        NzTooltipDirective,
        FormsModule,
        NzDrawerContentDirective,
        NzInputDirective,
        NzRadioComponent,
        NzRadioGroupComponent,
        DictItemEditFormComponent,
        CdkDropList,
        CdkDrag,
        CdkDragHandle,
        AuthorityDirective,
        MatIcon,
        NzCellAlignDirective
    ]
})
export class DictItemListComponent implements OnInit, OnDestroy {

    /* ------------------------------ 父级组件传入的参数 START ---------------------------------- */

    // 是否显示字典选项列表
    @Input() visibleSidebar: boolean = false;
    @Output() visibleSidebarChange: EventEmitter<boolean> = new EventEmitter<boolean>();

    @Input() dictTypeId!: number;
    @Input() dictTypeName!: string;

    /* ------------------------------ 父级组件传入的参数 END ---------------------------------- */

    // 列表数据
    listOfDictItemForDictTypeId: DictItem[] = [];

    // 列表加载状态
    _loading: boolean = true;

    dictItemCode = "";
    dictItemName = "";
    enabled: boolean | null = null;

    private readonly authorities = inject(Store).selectSignal(selectAuthorities);
    readonly canReorder = computed(() => this.authorities().includes('sys-dict-item:reorder'));
    sortField: string | null = null;
    sortOrder: string | null = null;
    filtered = false;
    saving = false;
    loadFailed = false;
    highlightedId?: number;
    undo?: {items: DictItem[], movedId: number};
    private undoTimer?: ReturnType<typeof setTimeout>;
    private highlightTimer?: ReturnType<typeof setTimeout>;
    private loadRequest?: Subscription;

    get reorderEnabled(): boolean {
        return this.canReorder() && !this.filtered && !this.sortField && !this._loading && !this.loadFailed
            && !this.saving && this.listOfDictItemForDictTypeId.length > 1;
    }

    /*复选框逻辑 start*/
    checked: boolean = false;
    indeterminate = false;
    setOfCheckedId: Set<number> = new Set<number>();

    dictItemIdToDelete!: number;

    updateCheckedSet(id: number, checked: boolean): void {
        if (checked) {
            this.setOfCheckedId.add(id);
        } else {
            this.setOfCheckedId.delete(id);
        }
    }

    onAllChecked(checked: boolean): void {
        this.listOfDictItemForDictTypeId.forEach(({id}) => this.updateCheckedSet(id, checked));
        this.refreshCheckedStatus();
    }

    refreshCheckedStatus(): void {
        this.checked = this.listOfDictItemForDictTypeId.length > 0 && this.listOfDictItemForDictTypeId.every(({id}) => this.setOfCheckedId.has(id));
        this.indeterminate = this.listOfDictItemForDictTypeId.some(({id}) => this.setOfCheckedId.has(id)) && !this.checked;
    }

    onItemChecked(id: number, checked: boolean): void {
        this.updateCheckedSet(id, checked);
        this.refreshCheckedStatus();
    }

    /*复选框逻辑 end*/

    // ~ 字典选项表单相关 START ------------------------------------------------------

    formDialogDisplay: boolean = false;
    dictItemId?: number;

    // ~ 字典选项表单相关 END ------------------------------------------------------
    cancelButtonDisabled: boolean = false;
    showTooltip: boolean = false;

    constructor(private readonly dictItemService: DictItemService,
                private readonly messageService: NzMessageService,
                private readonly modal: NzModalService) {
    }

    ngOnInit(): void {
        this.search();
    }

    ngOnDestroy(): void {
        this.loadRequest?.unsubscribe();
        this.clearFeedback();
    }

    onQueryParamsChange(params: NzTableQueryParams): void {
        const sort = params.sort.find(item => item.value);
        if (this.sortField === (sort?.key ?? null) && this.sortOrder === (sort?.value ?? null)) return;
        this.sortField = sort?.key ?? null;
        this.sortOrder = sort?.value ?? null;
        this.search();
    }

    restoreOrder(): void {
        this.sortField = this.sortOrder = null;
        this.search();
    }

    search(): void {
        this.loadRequest?.unsubscribe();
        this.clearFeedback();
        this._loading = true;
        this.filtered = !!(this.dictItemCode || this.dictItemName || this.enabled != null);
        this.loadRequest = this.dictItemService.list({
            sortField: this.sortField,
            sortOrder: this.sortOrder,
            dictTypeId: this.dictTypeId,
            dictItemCode: this.dictItemCode,
            dictItemName: this.dictItemName,
            enabled: this.enabled
        }).subscribe({
            next: items => {
                this.listOfDictItemForDictTypeId = items;
                this._loading = this.loadFailed = false;
                this.setOfCheckedId.clear();
                this.refreshCheckedStatus();
            },
            error: err => {
                this._loading = false;
                this.loadFailed = true;
                this.messageService.error(err.error?.errorTips || '加载失败，请重试');
            }
        });
    }

    clearFilters() {
        this.dictItemName = '';
        this.dictItemCode = '';
        this.enabled = null;
        this.search();
    }

    /**
     * 关闭弹窗
     */
    hide() {
        this.visibleSidebarChange.emit(false);
    }


    dictItemStatusChange(rowData: DictItem) {
        rowData.switchLoading = true;
        const id: number = rowData['id'];
        if (!rowData.enabled) {
            this.dictItemService.enabled(id).subscribe({
                next: x => {
                    rowData.switchLoading = false;
                    rowData.enabled = !rowData.enabled;
                    this.messageService.create('success', '已启用');
                },
                error: err => {
                    this.errorMessage(err, rowData);
                }
            })
        } else {
            this.dictItemService.disabled(id).subscribe({
                next: x => {
                    rowData.switchLoading = false;
                    rowData.enabled = !rowData.enabled;
                    this.messageService.create('success', '已禁用');
                },
                error: err => {
                    this.errorMessage(err, rowData);
                }
            })
        }
    }

    errorMessage(err: any, rowData: DictItem) {
        let tips;
        if (err.error.msg) {
            tips = err.error.msg;
        } else {
            tips = err.error.error;
        }
        this.messageService.create('success', tips);
        rowData.switchLoading = false;
        setTimeout(() => {
            rowData['enabled'] = !rowData['enabled'];
        }, 500);
    }

    /**
     * 显示编辑弹窗
     */
    showEditFormDialog(id?: number) {
        this.formDialogDisplay = true;
        this.dictItemId = id;
    }

    /**
     * 单个删除
     * @param id
     */
    beforeConfirm = (): Observable<boolean> => {
        this.cancelButtonDisabled = true;
        return new Observable(observer => {
            this.dictItemService.deleteById(this.dictItemIdToDelete)
                .pipe(
                    finalize(() => {
                        observer.complete(); // 确保在流结束时完成订阅
                    })
                )
                .subscribe({
                    next: x => {
                        observer.next(true);
                        this.setOfCheckedId.clear();
                        this.refreshCheckedStatus();
                        this.messageService.create('success', '操作成功');
                        this.search();
                        this.cancelButtonDisabled = false;
                    },
                    error: err => {
                        observer.next(false);
                        this.messageService.create('error', err.error?.errorTips);
                        this.cancelButtonDisabled = false;
                    }
                });
        });
    }

    /**
     * 批量删除 确认
     */
    batchDeleteConfirm(): void {
        const modalRef = this.modal.confirm({
            nzTitle: '你确定要删除选中的字典选项吗？',
            nzOkDanger: true,
            nzOnOk: () =>
                new Promise<void>((resolve, reject) => {
                    // 禁用取消按钮
                    modalRef.updateConfig({
                        nzCancelDisabled: true,
                        nzClosable: false
                    });

                    this.dictItemService.deleteByIds(this.setOfCheckedId).subscribe({
                        next: x => {
                            this.setOfCheckedId.clear();
                            this.refreshCheckedStatus();
                            this.messageService.create('success', '操作成功');
                            this.search();
                            resolve(); // 关闭弹窗
                        },
                        error: err => {
                            this.messageService.create('error', err.error.msg);
                            modalRef.updateConfig({
                                nzCancelDisabled: false,
                                nzClosable: true
                            }); // 恢复取消按钮
                            reject(); // 阻止关闭弹窗
                        }
                    });
                })
        });
    }

    drop(event: CdkDragDrop<unknown>): void {
        if (event.isPointerOverContainer) this.move(event.previousIndex, event.currentIndex);
    }

    onHandleKey(event: KeyboardEvent, index: number): void {
        const targets: Record<string, number> = {
            ArrowUp: index - 1,
            ArrowDown: index + 1,
            Home: 0,
            End: this.listOfDictItemForDictTypeId.length - 1
        };
        if (event.altKey && Object.hasOwn(targets, event.key)) {
            event.preventDefault();
            this.move(index, targets[event.key]);
        }
    }

    move(from: number, to: number): void {
        const items = [...this.listOfDictItemForDictTypeId];
        if (!this.reorderEnabled || from === to || !items[from] || !items[to]) return;
        const movedId = items[from].id;
        moveItemInArray(items, from, to);
        this.saveOrder(items, movedId, false);
    }

    undoOrder(): void {
        if (this.undo && this.reorderEnabled) this.saveOrder(this.undo.items, this.undo.movedId, true);
    }

    private clearFeedback(): void {
        clearTimeout(this.undoTimer);
        clearTimeout(this.highlightTimer);
        this.highlightedId = undefined;
        this.undo = undefined;
    }

    private saveOrder(items: DictItem[], movedId: number, undoing: boolean): void {
        const previous = this.listOfDictItemForDictTypeId;
        this.clearFeedback();
        this.saving = true;
        this.listOfDictItemForDictTypeId = items;
        this.dictItemService.reorder(this.dictTypeId, previous.map(row => row.id), items.map(row => row.id))
            .subscribe({
                next: () => {
                    this.saving = false;
                    items.forEach((row, index) => row.sort = index + 1);
                    this.highlightedId = movedId;
                    this.highlightTimer = setTimeout(() => this.highlightedId = undefined, 1000);
                    if (undoing) {
                        this.messageService.success('已撤销排序');
                    } else {
                        this.undo = {items: previous, movedId};
                        this.undoTimer = setTimeout(() => this.undo = undefined, 5000);
                    }
                },
                error: err => {
                    this.saving = false;
                    this.listOfDictItemForDictTypeId = previous;
                    this.messageService.error(err.error?.errorTips || err.error?.msg || '排序保存失败，正在重新加载');
                    this.search();
                }
            });
    }
}
