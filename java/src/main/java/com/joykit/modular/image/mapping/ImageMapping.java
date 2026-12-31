package com.joykit.modular.image.mapping;

import com.joykit.modular.image.po.ImagePO;
import com.joykit.modular.image.vo.ImageVO;
import org.springframework.stereotype.Component;

@Component
public class ImageMapping {
    public ImageVO poToVo(ImagePO po, String thumbnailUrl, String contentUrl, String publicUrl, String absolutePath) {
        return new ImageVO(
                po.getId(),
                po.getName(),
                po.getRelativePath(),
                absolutePath,
                po.getFileSize() == null ? 0 : po.getFileSize(),
                po.getWidth(),
                po.getHeight(),
                thumbnailUrl,
                contentUrl,
                publicUrl);
    }
}
