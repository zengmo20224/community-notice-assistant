package cn.raglex.community.notice;

import cn.iocoder.yudao.framework.common.pojo.PageParam;

/**
 * Adapted from 芋道 (iocoder), yudao-module-system NoticePageReqVO.
 * Source revision 8e43004cf68a405cd3485f98f8a539b97ca6544a.
 * Community status: 0 draft, 1 published, 2 editing, 3 withdrawn.
 */
public class NoticePageReqVO extends PageParam {

    private String title;

    private Integer status;

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
}
