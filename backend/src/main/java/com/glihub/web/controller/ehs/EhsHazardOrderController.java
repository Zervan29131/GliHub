package com.glihub.web.controller.ehs;

import java.io.File;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.constant.Constants;
import com.glihub.common.core.controller.BaseController;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.core.page.TableDataInfo;
import com.glihub.common.utils.file.FileUploadUtils;
import com.glihub.ehs.domain.EhsHazardOrder;
import com.glihub.ehs.service.EhsClosedLoopService;

@RestController
@RequestMapping("/ehs/order")
public class EhsHazardOrderController extends BaseController
{
    private final EhsClosedLoopService closedLoopService;

    public EhsHazardOrderController(EhsClosedLoopService closedLoopService)
    {
        this.closedLoopService = closedLoopService;
    }

    @GetMapping("/list")
    public TableDataInfo list(EhsHazardOrder query)
    {
        startPage();
        List<EhsHazardOrder> rows = closedLoopService.selectOrderList(query);
        return getDataTable(rows);
    }

    @GetMapping("/{orderId}")
    public AjaxResult detail(@PathVariable Long orderId)
    {
        return success(closedLoopService.selectOrderById(orderId));
    }

    @PostMapping
    public AjaxResult create(@RequestBody EhsHazardOrder order)
    {
        return success(closedLoopService.createOrder(order, safeUser()));
    }

    @PutMapping
    public AjaxResult modify(@RequestBody EhsHazardOrder order)
    {
        return toAjax(closedLoopService.updateOrder(order, safeUser()));
    }

    @DeleteMapping("/{orderIds}")
    public AjaxResult remove(@PathVariable Long[] orderIds)
    {
        return toAjax(closedLoopService.deleteOrderByIds(orderIds));
    }

    @PostMapping("/{orderId}/rectify-upload")
    public AjaxResult uploadRectifyAndRecheck(
            @PathVariable Long orderId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "rectifyNote", required = false) String rectifyNote) throws Exception
    {
        String relUrl = FileUploadUtils.upload(GliHubConfig.getUploadPath(), file);
        String subPath = relUrl.replaceFirst("^" + Constants.RESOURCE_PREFIX, "");
        File localFile = new File(GliHubConfig.getProfile(), subPath).getAbsoluteFile();

        Map<String, Object> res = closedLoopService.submitOrderRectification(
                orderId, localFile.getAbsolutePath(), relUrl, rectifyNote, safeUser());
        return success(res);
    }

    @PostMapping("/{orderId}/rectify-sample")
    public AjaxResult rectifyWithSample(@PathVariable Long orderId, @RequestBody Map<String, Object> body)
    {
        String sampleRel = String.valueOf(body.getOrDefault("sampleRelPath", "archive/images/BikesHelmets0.png"));
        if (sampleRel.contains(".."))
        {
            return error("非法路径");
        }
        File sampleFile = GliHubConfig.resolveSampleImageFile(sampleRel);
        if (!sampleFile.exists())
        {
            return error("样本图像不存在: " + sampleRel);
        }
        String note = String.valueOf(body.getOrDefault("rectifyNote", "现场已完成安全帽补戴与违章整改复查"));
        Map<String, Object> res = closedLoopService.submitOrderRectification(
                orderId, sampleFile.getAbsolutePath(), "/sample-images/" + sampleRel, note, safeUser());
        return success(res);
    }

    private String safeUser()
    {
        try { return getUsername(); } catch (Exception e) { return "admin"; }
    }
}
