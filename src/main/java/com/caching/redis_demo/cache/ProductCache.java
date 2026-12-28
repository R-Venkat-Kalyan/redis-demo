//package com.caching.redis_demo.cache;
//
//import com.caching.redis_demo.dto.CacheEntry;
//import com.caching.redis_demo.dto.ProductResponse;
//import org.springframework.stereotype.Component;
//
//import java.time.LocalDateTime;
//import java.util.concurrent.ConcurrentHashMap;
//
//@Component
//public class ProductCache {
//
//    private  final ConcurrentHashMap<String, CacheEntry> cacheMap = new ConcurrentHashMap<>();
//
//    public void put(String productId, ProductResponse response){
//        LocalDateTime expire = LocalDateTime.now().plusSeconds(5);
//        cacheMap.put(productId, new CacheEntry(response, expire));
//    }
//
//    public ProductResponse get(String productId){
//        CacheEntry entry = cacheMap.get(productId);
//        // Cache miss
//        if (entry == null) {
//            return null;
//        }
//        // Expired entry
//        if (entry.expirationTime().isBefore(LocalDateTime.now())) {
//            cacheMap.remove(productId);
//            return null;
//        }
//        // Cache hit
//        return entry.response();
//    }
//
//    public void evict(String productId){
//        cacheMap.remove(productId);
//    }
//
//    public boolean contains(String productId){
//        return cacheMap.containsKey(productId);
//    }
//
//}
