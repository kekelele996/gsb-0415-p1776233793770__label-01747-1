// -*- coding: utf-8 -*-
package com.scenic.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.scenic.ticket.common.BusinessException;
import com.scenic.ticket.dto.TicketTypeDTO;
import com.scenic.ticket.entity.ScenicSpot;
import com.scenic.ticket.entity.TicketType;
import com.scenic.ticket.mapper.ScenicSpotMapper;
import com.scenic.ticket.mapper.TicketTypeMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 票种管理服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TicketTypeService {

    private final TicketTypeMapper ticketTypeMapper;
    private final ScenicSpotMapper scenicSpotMapper;
    private final OperationLogService logService;

    /**
     * 分页查询票种
     */
    public IPage<TicketType> listTicketTypes(int page, int size, Long scenicSpotId,
                                              String category, Integer status, String name,
                                              String sortField, String sortOrder) {
        LambdaQueryWrapper<TicketType> wrapper = new LambdaQueryWrapper<>();

        if (scenicSpotId != null) {
            wrapper.eq(TicketType::getScenicSpotId, scenicSpotId);
        }
        if (category != null && !category.isEmpty()) {
            wrapper.eq(TicketType::getCategory, category);
        }
        if (status != null) {
            wrapper.eq(TicketType::getStatus, status);
        }
        if (name != null && !name.isEmpty()) {
            wrapper.like(TicketType::getName, name);
        }

        wrapper.orderByDesc(TicketType::getCreatedAt);

        // 需要对计算字段排序时，先查询所有数据再排序分页
        if (sortField != null && !sortField.isEmpty()) {
            List<TicketType> allRecords = ticketTypeMapper.selectList(wrapper);

            // 填充景区名称和计算今日剩余可购数量
            allRecords.forEach(tt -> {
                ScenicSpot spot = scenicSpotMapper.selectById(tt.getScenicSpotId());
                if (spot != null) {
                    tt.setScenicSpotName(spot.getName());
                }
                tt.setTodayRemaining(calculateTodayRemaining(tt));
            });

            // 全量数据排序
            allRecords.sort((a, b) -> {
                int compareResult = 0;
                switch (sortField) {
                    case "todayRemaining":
                        compareResult = compareNullSafe(a.getTodayRemaining(), b.getTodayRemaining());
                        break;
                    case "soldToday":
                        compareResult = compareNullSafe(a.getSoldToday(), b.getSoldToday());
                        break;
                    case "stock":
                        compareResult = compareNullSafe(a.getStock(), b.getStock());
                        break;
                    case "dailyLimit":
                        compareResult = compareNullSafe(a.getDailyLimit(), b.getDailyLimit());
                        break;
                    default:
                        return 0;
                }
                return "descending".equals(sortOrder) ? -compareResult : compareResult;
            });

            // 手动分页
            int total = allRecords.size();
            int start = (page - 1) * size;
            int end = Math.min(start + size, total);
            List<TicketType> pageRecords = start >= total ? new ArrayList<>() : allRecords.subList(start, end);

            Page<TicketType> result = new Page<>(page, size);
            result.setRecords(pageRecords);
            result.setTotal(total);
            return result;
        }

        // 无需排序时使用原生分页
        IPage<TicketType> result = ticketTypeMapper.selectPage(new Page<>(page, size), wrapper);
        result.getRecords().forEach(tt -> {
            ScenicSpot spot = scenicSpotMapper.selectById(tt.getScenicSpotId());
            if (spot != null) {
                tt.setScenicSpotName(spot.getName());
            }
            tt.setTodayRemaining(calculateTodayRemaining(tt));
        });
        return result;
    }

    private int compareNullSafe(Integer a, Integer b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        return a.compareTo(b);
    }

    /**
     * 获取某景区下启用的票种（售票用）
     */
    public List<TicketType> listActiveBySpot(Long scenicSpotId) {
        List<TicketType> list = ticketTypeMapper.selectList(
                new LambdaQueryWrapper<TicketType>()
                        .eq(TicketType::getScenicSpotId, scenicSpotId)
                        .eq(TicketType::getStatus, 1)
                        .gt(TicketType::getStock, 0)
                        .orderByAsc(TicketType::getPrice)
        );
        list.forEach(tt -> tt.setTodayRemaining(calculateTodayRemaining(tt)));
        return list;
    }

    /**
     * 获取票种详情
     */
    public TicketType getById(Long id) {
        TicketType tt = ticketTypeMapper.selectById(id);
        if (tt == null) {
            throw new BusinessException("票种不存在");
        }
        ScenicSpot spot = scenicSpotMapper.selectById(tt.getScenicSpotId());
        if (spot != null) {
            tt.setScenicSpotName(spot.getName());
        }
        tt.setTodayRemaining(calculateTodayRemaining(tt));
        return tt;
    }

    /**
     * 计算今日剩余可购数量
     */
    private Integer calculateTodayRemaining(TicketType tt) {
        if (tt.getDailyLimit() == null || tt.getDailyLimit() == 0) {
            return tt.getStock();
        }
        int soldToday = tt.getSoldToday() != null ? tt.getSoldToday() : 0;
        int remaining = tt.getDailyLimit() - soldToday;
        return Math.max(0, Math.min(remaining, tt.getStock()));
    }

    /**
     * 新增票种
     */
    public void create(TicketTypeDTO dto) {
        ScenicSpot spot = scenicSpotMapper.selectById(dto.getScenicSpotId());
        if (spot == null) {
            throw new BusinessException("关联景区不存在");
        }

        TicketType tt = new TicketType();
        tt.setScenicSpotId(dto.getScenicSpotId());
        tt.setName(dto.getName());
        tt.setDescription(dto.getDescription());
        tt.setPrice(dto.getPrice());
        tt.setOriginalPrice(dto.getOriginalPrice());
        tt.setStock(dto.getStock());
        tt.setDailyLimit(dto.getDailyLimit());
        tt.setSoldToday(0);
        tt.setValidDays(dto.getValidDays() != null ? dto.getValidDays() : 1);
        tt.setCategory(dto.getCategory() != null ? dto.getCategory() : "ADULT");
        tt.setStatus(dto.getStatus() != null ? dto.getStatus() : 1);

        ticketTypeMapper.insert(tt);
        log.info("新增票种: name={}, scenicSpot={}", tt.getName(), spot.getName());
    }

    /**
     * 修改票种
     */
    public void update(Long id, TicketTypeDTO dto) {
        TicketType tt = ticketTypeMapper.selectById(id);
        if (tt == null) {
            throw new BusinessException("票种不存在");
        }

        if (dto.getName() != null) tt.setName(dto.getName());
        if (dto.getDescription() != null) tt.setDescription(dto.getDescription());
        if (dto.getPrice() != null) tt.setPrice(dto.getPrice());
        if (dto.getOriginalPrice() != null) tt.setOriginalPrice(dto.getOriginalPrice());
        if (dto.getStock() != null) tt.setStock(dto.getStock());
        if (dto.getDailyLimit() != null) tt.setDailyLimit(dto.getDailyLimit());
        if (dto.getValidDays() != null) tt.setValidDays(dto.getValidDays());
        if (dto.getCategory() != null) tt.setCategory(dto.getCategory());

        ticketTypeMapper.updateById(tt);
        log.info("修改票种: id={}, name={}", id, tt.getName());
    }

    /**
     * 删除票种
     */
    public void delete(Long id) {
        TicketType tt = ticketTypeMapper.selectById(id);
        if (tt == null) {
            throw new BusinessException("票种不存在");
        }
        ticketTypeMapper.deleteById(id);
        log.info("删除票种: id={}, name={}", id, tt.getName());
    }

    /**
     * 上架/下架票种
     */
    public void toggleStatus(Long id) {
        TicketType tt = ticketTypeMapper.selectById(id);
        if (tt == null) {
            throw new BusinessException("票种不存在");
        }
        tt.setStatus(tt.getStatus() == 1 ? 0 : 1);
        ticketTypeMapper.updateById(tt);
        log.info("切换票种状态: id={}, status={}", id, tt.getStatus());
    }

    /**
     * 调整库存
     */
    public void adjustStock(Long id, Integer stock) {
        TicketType tt = ticketTypeMapper.selectById(id);
        if (tt == null) {
            throw new BusinessException("票种不存在");
        }
        if (stock < 0) {
            throw new BusinessException("库存不能小于0");
        }
        tt.setStock(stock);
        ticketTypeMapper.updateById(tt);
        log.info("调整库存: id={}, name={}, stock={}", id, tt.getName(), stock);
    }
}
