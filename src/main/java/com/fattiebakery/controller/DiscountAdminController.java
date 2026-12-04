package com.fattiebakery.controller;

import com.fattiebakery.dto.DiscountForm;
import com.fattiebakery.exception.InvalidDiscountException;
import com.fattiebakery.service.DiscountCodeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Owns EVERY /admin/discounts/** route. The old delete handler in AdminController must be
 * removed, otherwise Spring fails at startup with "Ambiguous mapping".
 */
@Controller
@RequestMapping("/admin/discounts")
@RequiredArgsConstructor
public class DiscountAdminController {

    private final DiscountCodeService discountCodeService;

    @GetMapping
    public String list(Model model) {
        model.addAttribute("discounts", discountCodeService.getAllDiscountCodes());
        model.addAttribute("discount", new DiscountForm());
        return "admin/discounts";
    }

    @PostMapping("/save")
    public String save(@Valid @ModelAttribute("discount") DiscountForm form,
                       BindingResult result,
                       Model model,
                       RedirectAttributes ra) {

        // Layer 1: field rules (Bean Validation) already ran -> result.hasErrors()
        if (!result.hasErrors()) {
            try {
                // Layer 2: business rules (inside the service)
                discountCodeService.saveFromForm(form);
                ra.addFlashAttribute("success", "Đã lưu mã ưu đãi.");
                return "redirect:/admin/discounts";
            } catch (InvalidDiscountException e) {
                result.reject("discount.invalid", e.getMessage());
            } catch (DataIntegrityViolationException e) {
                // Layer 3: the DB unique constraint, e.g. two admins saving the same code at once
                result.rejectValue("code", "discount.duplicate", "Mã này đã tồn tại.");
            }
        }

        // Re-render (no redirect) so the admin keeps what they typed and sees the errors.
        model.addAttribute("discounts", discountCodeService.getAllDiscountCodes());
        return "admin/discounts";
    }

    @PostMapping("/toggle/{id}")
    public String toggle(@PathVariable Long id, RedirectAttributes ra) {
        try {
            boolean active = discountCodeService.toggleActive(id);
            ra.addFlashAttribute("success", active ? "Đã bật mã ưu đãi." : "Đã tắt mã ưu đãi.");
        } catch (InvalidDiscountException e) {
            ra.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/discounts";
    }

    @PostMapping("/delete/{id}")
    public String delete(@PathVariable Long id, RedirectAttributes ra) {
        try {
            discountCodeService.delete(id);
            ra.addFlashAttribute("success", "Đã xóa mã ưu đãi.");
        } catch (InvalidDiscountException e) {
            ra.addFlashAttribute("error", e.getMessage());
        } catch (DataIntegrityViolationException e) {
            ra.addFlashAttribute("error", "Không thể xóa mã này vì đang được đơn hàng tham chiếu. Hãy tắt mã.");
        }
        return "redirect:/admin/discounts";
    }
}
