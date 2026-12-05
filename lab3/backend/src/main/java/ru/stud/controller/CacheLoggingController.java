package ru.stud.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.stud.cache.L2CacheStatsAspect;

@RestController
@RequestMapping("/admin/cache-logging")
public class CacheLoggingController {

    private final L2CacheStatsAspect aspect;

    public CacheLoggingController(L2CacheStatsAspect aspect) {
        this.aspect = aspect;
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setEnabled(@RequestParam("enabled") boolean enabled) {
        aspect.setEnabled(enabled);
    }
}
