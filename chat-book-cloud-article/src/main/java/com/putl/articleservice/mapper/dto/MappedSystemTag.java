package com.putl.articleservice.mapper.dto;

import com.putl.articleservice.mapper.entity.SystemTagDO;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class MappedSystemTag extends SystemTagDO {
    private Integer authorTagId;
}
