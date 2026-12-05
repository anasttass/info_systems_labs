package ru.stud.cache;

import jakarta.persistence.EntityManagerFactory;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Aspect;
import org.ehcache.shadow.org.terracotta.statistics.Statistic;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

@Aspect
@Component
public class L2CacheStatsAspect {
    private static final Logger logger = LoggerFactory.getLogger(L2CacheStatsAspect.class);
    private final Statistics statistics;
    private final AtomicBoolean enabled = new AtomicBoolean(false);


    public L2CacheStatsAspect(EntityManagerFactory entityManagerFactory) {
        this.statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    }

    public void setEnabled(boolean enabled){
        this.enabled.set(enabled);
    }

    @AfterReturning(pointcut = "@annotation(tracked)", argNames = "tracked")
    public void logStats(LogL2CacheStats tracked){
        if(!enabled.get()){
            return;
        }
        var region = statistics.getCacheRegionStatistics(tracked.value());
        if(region!=null){
            logger.info("L2 cache region={} hitsTotal={} missesTotal={}",
                    tracked.value(), region.getHitCount(), region.getMissCount());
        }
    }
}
