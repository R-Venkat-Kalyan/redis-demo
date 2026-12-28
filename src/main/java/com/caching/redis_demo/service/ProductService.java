package com.caching.redis_demo.service;

//import com.caching.redis_demo.cache.ProductCache;
import com.caching.redis_demo.dto.CreateProductRequest;
import com.caching.redis_demo.dto.ProductResponse;
import com.caching.redis_demo.dto.UpdateProductRequest;
import com.caching.redis_demo.entity.Product;
import com.caching.redis_demo.exception.ProductAlreadyExistsException;
import com.caching.redis_demo.exception.ProductNotFoundException;
import com.caching.redis_demo.repo.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductRepository productRepository;
//    private final ProductCache cache;

    @CacheEvict(value = "productsList", allEntries = true)
    public ProductResponse createProduct(CreateProductRequest request) {
        if (productRepository.existsByProductId(request.productId())) {
            throw new ProductAlreadyExistsException("Product already exists: " + request.productId());
        }
        Product product = new Product(request.productId(), request.name(), request.description(), request.category(), request.price(), request.availableCount());
        Product savedProduct = productRepository.save(product);
        return mapToResponse(savedProduct);
    }


    @Cacheable(value = "products", key = "#productId", sync = true)
    public ProductResponse getProduct(String productId) {

        Product product = productRepository.findByProductId(productId)
                .orElseThrow(() ->
                        new ProductNotFoundException("Product Not Found: " + productId));

        return mapToResponse(product);
    }


    @Cacheable(value = "productsList")
    public List<ProductResponse> getAllProducts() {
        return productRepository.findAll().stream().map(this::mapToResponse).toList();

    }

    //    @CachePut(value = "products", key = "#productId")
    @Caching(
            put = {@CachePut(value = "products", key = "#productId")},
            evict = {@CacheEvict(value = "productsList", allEntries = true)}
    )
    public ProductResponse updateProduct(String productId, UpdateProductRequest request) {
        Product product = productRepository.findByProductId(productId).orElseThrow(() ->
                new ProductNotFoundException("Product Not Found: " + productId));
        product.setName(request.name());
        product.setCategory(request.category());
        product.setDescription(request.description());
        product.setPrice(request.price());
        product.setAvailableQuantity(request.availableQuantity());
        Product updatedProduct = productRepository.save(product);
        return mapToResponse(updatedProduct);
    }

    //    @CacheEvict(value = "products", key = "#productId")
    @Caching(
            evict = {
                    @CacheEvict(value = "products", key = "#productId"),
                    @CacheEvict(value = "productsList", allEntries = true)
            }
    )
    public void deleteProduct(String productId) {
        Product product = productRepository.findByProductId(productId).orElseThrow(() ->
                new ProductNotFoundException("Product Not Found: " + productId));
        productRepository.delete(product);

    }


    private ProductResponse mapToResponse(Product product) {
        return new ProductResponse(product.getProductId(), product.getName(), product.getDescription(),
                product.getCategory(), product.getPrice(), product.getAvailableQuantity(), product.getUpdatedAt());
    }
}
