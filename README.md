# Spring Boot + Redis Caching --- Complete Learning Recap

A practical revision guide for the Product Catalog API built with Spring
Boot, MySQL, Spring Cache, and hosted Upstash Redis.

------------------------------------------------------------------------

## 1. Project overview

### Goal

Add caching to a Spring Boot Product Catalog API so frequently requested
product data can be served without repeatedly querying MySQL.

### Technology stack

-   Java and Spring Boot
-   Spring Web
-   Spring Data JPA
-   MySQL --- primary database and source of truth
-   Spring Cache --- caching abstraction
-   Spring Data Redis --- Redis integration
-   Upstash Redis --- hosted Redis service
-   Maven
-   Postman for API testing

### What was implemented

-   Product CRUD APIs and DTO validation
-   Manual in-memory caching using `ConcurrentHashMap`
-   Manual TTL and lazy expiration
-   Spring Cache annotations
-   Individual product and product-list caches
-   Cache invalidation after create, update, and delete
-   Hosted Redis connection through Upstash
-   JSON value serialization and string cache keys
-   Five-minute cache TTL
-   Verification using Upstash Data Browser and SQL logs
-   `sync = true` on the individual product read method

------------------------------------------------------------------------

## 2. Caching fundamentals

### What is caching?

Caching temporarily stores frequently accessed data in a faster storage
layer. Subsequent requests can reuse the cached result instead of
repeatedly accessing the original data source.

Without caching:

``` text
Request -> Spring Boot -> MySQL -> Response
Request -> Spring Boot -> MySQL -> Response
Request -> Spring Boot -> MySQL -> Response
```

With cache-aside:

``` text
First request  -> Redis MISS -> MySQL -> Store in Redis -> Response
Second request -> Redis HIT  ---------------------------> Response
Third request  -> Redis HIT  ---------------------------> Response
```

### Why use caching?

-   Improve response time for frequently accessed data.
-   Reduce repeated database queries.
-   Reduce pressure on the primary database.
-   Help the application handle more read traffic.
-   Reduce database resource consumption.

### Cache hit and cache miss

-   **Cache hit:** The requested key exists in the cache and can be
    returned.
-   **Cache miss:** The requested key is absent or expired, so the
    application must load the data from the source.

### Cache-aside pattern

This is the pattern used in the Product Catalog.

1.  The application checks Redis.
2.  If the key exists, return the cached value.
3.  If the key is absent, query MySQL.
4.  Convert the result into the response representation.
5.  Store the result in Redis.
6.  Return the response.

The application controls when to read, populate, update, and evict the
cache.

### Other caching patterns

  -----------------------------------------------------------------------
  Pattern                             Meaning
  ----------------------------------- -----------------------------------
  Cache-aside                         Application checks cache and loads
                                      from the database on a miss.

  Read-through                        Cache layer is responsible for
                                      loading missing data from the
                                      source.

  Write-through                       A write updates the cache and
                                      backing store as part of the write
                                      flow.

  Write-behind                        Cache accepts a write and persists
                                      it to the backing store
                                      asynchronously.
  -----------------------------------------------------------------------

For this project, remember **cache-aside**.

------------------------------------------------------------------------

## 3. Manual caching with `ConcurrentHashMap`

Before using Redis, caching was implemented manually inside the
application.

``` java
@Component
public class ProductCache {

    private final ConcurrentHashMap<String, ProductResponse> cacheMap =
            new ConcurrentHashMap<>();

    public void put(String productId, ProductResponse response) {
        cacheMap.put(productId, response);
    }

    public ProductResponse get(String productId) {
        return cacheMap.get(productId);
    }

    public void evict(String productId) {
        cacheMap.remove(productId);
    }
}
```

### Why `ConcurrentHashMap`?

A Spring Boot application can process multiple requests concurrently.
`ConcurrentHashMap` supports concurrent access and updates without
requiring the application to synchronize every map operation manually.

### Why cache `ProductResponse` instead of the JPA entity?

-   Cache only the data the API needs to return.
-   Avoid exposing persistence entities.
-   Avoid unnecessary entity relationships and lazy-loading
    complications.
-   Keep the cached representation aligned with the API response.

### Manual cache-aside example

``` java
public ProductResponse getProduct(String productId) {

    ProductResponse cached = productCache.get(productId);

    if (cached != null) {
        return cached;
    }

    Product product = productRepository
            .findByProductId(productId)
            .orElseThrow(() ->
                    new ResourceNotFoundException("Product not found"));

    ProductResponse response = mapToResponse(product);

    productCache.put(productId, response);

    return response;
}
```

### Limitation of local in-memory caching

The map belongs to one JVM.

If three Spring Boot instances run independently, each instance has its
own map. Their cached values can differ, and an application restart
clears that instance's local cache.

This motivated using an external shared cache such as Redis.

------------------------------------------------------------------------

## 4. TTL --- Time To Live

TTL determines how long a cache entry remains valid.

Example:

``` text
Product: PROD101
Cached at: 10:00
TTL: 5 minutes
Expires: 10:05
```

After expiration, a later request experiences a cache miss and can
reload the value from MySQL.

### Manual TTL implementation

A record was used to hold the response and its expiry time:

``` java
public record CacheEntry(
        ProductResponse productResponse,
        LocalDateTime expiryTime
) {}
```

On insertion:

``` java
LocalDateTime expire = LocalDateTime.now().plusMinutes(5);

cacheMap.put(
        productId,
        new CacheEntry(response, expire)
);
```

On retrieval:

``` java
if (!entry.expiryTime().isAfter(LocalDateTime.now())) {
    cacheMap.remove(productId);
    return null;
}
```

This is **lazy expiration**: an expired entry is removed when it is
accessed. An expired entry that is never accessed again can remain in
the map until another cleanup mechanism removes it.

### TTL concepts

  -----------------------------------------------------------------------
  Term                                Meaning
  ----------------------------------- -----------------------------------
  TTL                                 How long an entry remains valid

  Lazy expiration                     Remove an expired entry when it is
                                      accessed

  Active expiration                   Cache system periodically checks
                                      for expired entries

  Eviction                            Remove entries to free memory or
                                      invalidate data
  -----------------------------------------------------------------------

**Important:** TTL limits how long an entry can remain in the cache. It
does not automatically synchronize Redis with MySQL whenever MySQL
changes.

------------------------------------------------------------------------

## 5. Spring Cache abstraction

Spring Cache provides a common abstraction so application code can use
caching annotations without manually implementing cache lookup and
storage logic in every service method.

### Maven dependency

``` xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-cache</artifactId>
</dependency>
```

### Enable caching

``` java
@Configuration
@EnableCaching
public class CacheConfig {
}
```

`@EnableCaching` activates Spring's cache infrastructure. Spring uses
cache interceptors and AOP proxies to apply the cache operations.

### `@Cacheable`

``` java
@Cacheable(value = "products", key = "#productId")
public ProductResponse getProduct(String productId) {
    // Fetch product from MySQL
}
```

Behavior:

-   Spring checks the named cache for the key.
-   On a hit, it returns the cached result without executing the method.
-   On a miss, it executes the method and stores the returned result.

### `@CachePut`

``` java
@CachePut(value = "products", key = "#productId")
public ProductResponse updateProduct(
        String productId,
        UpdateProductRequest request) {

    // Update MySQL and return the updated response
}
```

Behavior:

-   Always executes the method.
-   Stores the returned result under the specified cache key.
-   Useful when the application wants to refresh a known cache entry
    after an update.

### `@CacheEvict`

``` java
@CacheEvict(value = "products", key = "#productId")
public void deleteProduct(String productId) {
    // Delete product from MySQL
}
```

Behavior:

-   Removes the specified cache entry.
-   By default, eviction happens after successful method execution.
-   `allEntries = true` clears every entry in that named cache.

Example:

``` java
@CacheEvict(value = "productsList", allEntries = true)
```

This clears `productsList`, not every cache in the application.

### `@Caching`

`@Caching` groups multiple cache operations on one method.

Update example:

``` java
@Caching(
    put = {
        @CachePut(value = "products", key = "#productId")
    },
    evict = {
        @CacheEvict(value = "productsList", allEntries = true)
    }
)
```

This updates the individual product cache and clears the cached product
list.

Delete example:

``` java
@Caching(
    evict = {
        @CacheEvict(value = "products", key = "#productId"),
        @CacheEvict(value = "productsList", allEntries = true)
    }
)
```

This evicts both the individual product and the complete product-list
cache.

### `value` and `key`

Example:

``` java
@Cacheable(value = "products", key = "#productId")
```

-   `value` (also known as `cacheNames`) is the cache name or namespace.
-   `key` identifies an entry inside that cache.
-   `#productId` is a Spring Expression Language (SpEL) reference to a
    method argument.

Conceptually:

``` text
Cache: products
    PROD101 -> ProductResponse
    PROD102 -> ProductResponse
    PROD103 -> ProductResponse
```

Common SpEL expressions:

  Expression               Meaning
  ------------------------ ----------------------------------------------
  `#productId`             Method parameter named `productId`
  `#p0`                    First method parameter
  `#a0`                    First method argument
  `#request.productId()`   Access an accessor on the request object
  `#result`                Method result in supported cache expressions

### How Spring caching works internally

At a high level:

1.  A call enters the Spring-managed proxy.
2.  The cache interceptor checks the configured cache operation.
3.  For `@Cacheable`, it checks the cache before invoking the method.
4.  On a cache hit, the method is skipped.
5.  On a miss, the method executes and its result is cached.
6.  `@CachePut` always invokes the method and stores its result.
7.  `@CacheEvict` removes the configured entry or entries.

**Important AOP limitation:** In the usual proxy-based configuration,
self-invocation (one method in a class calling another method in the
same class) does not pass through the proxy. Therefore, the called
method's caching annotation may not be applied.

------------------------------------------------------------------------

## 6. Cache invalidation strategy in the Product Catalog

A cache becomes stale when the database changes but the cache still
contains an older representation.

The implemented strategy was:

  CRUD operation   Individual `products` cache   `productsList` cache
  ---------------- ----------------------------- ----------------------
  Create           No action                     Evict all
  Read one         Populate on miss              No action
  Read all         No action                     Populate on miss
  Update           Put updated response          Evict all
  Delete           Evict product key             Evict all

### Why evict the list after a change?

Suppose the cached list is:

``` text
[PROD101, PROD102, PROD103]
```

If `PROD102` is deleted, the cached list is now incorrect. Evicting the
entire list ensures the next list request loads fresh data.

### Transaction consistency note

Spring cache annotations do not by themselves guarantee atomic
consistency between MySQL and Redis.

For production systems, consider transaction-aware cache management or
performing cache invalidation after the database transaction commits.
This avoids invalidating or populating cache entries based on a database
change that later rolls back.

------------------------------------------------------------------------

## 7. Redis fundamentals

### What is Redis?

Redis is an in-memory data store supporting key-value operations and
data structures. It can be used as a cache, database, message broker,
and streaming platform.

In this project:

-   MySQL is the source of truth.
-   Redis is the external cache.
-   Spring Boot accesses Redis over a network connection.

### Redis vs MySQL

  -----------------------------------------------------------------------
  Feature                 Redis                   MySQL
  ----------------------- ----------------------- -----------------------
  Primary storage model   In-memory data store    Relational database

  Data model              Key-value and data      Tables, rows, columns,
                          structures              relationships

  Typical role here       Cache                   Source of truth

  TTL                     Built-in key expiration Usually implemented
                                                  separately

  Sharing across app      Yes, when connected to  Yes, when connected to
  instances               the same Redis          the same database
                          deployment              
  -----------------------------------------------------------------------

Redis can be configured for persistence. However, Redis and MySQL have
different roles in this application.

### Redis data structures

  Structure    Typical use
  ------------ --------------------------------------
  String       Simple values and serialized objects
  Hash         Field-value records
  List         Ordered collections
  Set          Unique elements
  Sorted Set   Rankings and score-based ordering

Spring Cache with the configured JSON serializer stores serialized Java
values in Redis.

### Useful Redis commands

``` redis
SET product:PROD101 "iPhone"
GET product:PROD101
EXPIRE product:PROD101 300
TTL product:PROD101
DEL product:PROD101
EXISTS product:PROD101
```

Meaning:

-   `SET`: Store a value.
-   `GET`: Retrieve a value.
-   `EXPIRE`: Set a key's expiry in seconds.
-   `TTL`: Check remaining lifetime.
-   `DEL`: Delete a key.
-   `EXISTS`: Check whether a key exists.

Set a value with an expiry in one command:

``` redis
SET product:PROD101 "iPhone" EX 300
```

`EX 300` means 300 seconds, not 300 reads.

------------------------------------------------------------------------

## 8. Hosted Redis using Upstash

We used **Upstash Redis** so the project could use a real external Redis
service without installing Redis locally or relying on Docker.

### What is Upstash?

Upstash provides managed serverless data services, including hosted
Redis-compatible databases. The Redis instance runs remotely, and the
Spring Boot application connects to it over the network.

Conceptually:

``` text
Your computer
  |
  | Spring Boot application
  |
  | Redis connection over network (TLS)
  v
Upstash hosted Redis
```

The application does not need a locally installed Redis server for this
setup.

### Step 1: Create an Upstash database

1.  Open the Upstash website: https://upstash.com/
2.  Sign in or create an account.
3.  Open the Redis section in the dashboard.
4.  Create a Redis database.
5.  Choose a database name, for example `product-catalog-cache`.
6.  Choose a region suitable for your application.
7.  Create the database.

After creation, open the database details and locate the Redis
connection information.

### Step 2: Use Redis connection details, not the REST URL

Upstash may show more than one way to connect.

For Spring Data Redis, use the Redis TCP connection details:

-   Redis host
-   Redis port
-   Username
-   Password
-   TLS/SSL requirement

Do not paste the REST URL into the Redis host field.

**Important correction from our setup:** The host must be a hostname
only, without `https://`.

Incorrect:

``` properties
REDIS_HOST=https://your-database.upstash.io
```

Correct shape:

``` properties
REDIS_HOST=your-redis-hostname.upstash.io
```

Use the exact host and port displayed in your own Upstash database
dashboard. Do not guess or reuse example credentials.

### Step 3: Keep credentials in environment variables

The environment variables used by the project were:

``` properties
REDIS_HOST=your-redis-hostname
REDIS_PORT=6379
REDIS_USERNAME=default
REDIS_PASSWORD=your-secret-password
```

The values above are placeholders. Copy the actual connection values
from your Upstash dashboard.

A local `.env` file can hold these values if your IDE or environment
loader supplies them to the application.

**Important:** Spring Boot does not automatically load every `.env` file
just because it exists in the project root. Configure IntelliJ's run
configuration or another environment-variable loader to pass the
variables to the application.

Never commit the `.env` file or Redis password to Git. Add the file to
`.gitignore`.

Example `.gitignore` entry:

``` gitignore
.env
```

If a secret has accidentally been committed or shared, rotate it in the
provider dashboard.

### Step 4: Add Spring Data Redis dependency

``` xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-redis</artifactId>
</dependency>
```

This adds Spring Data Redis support and the Redis client integration
used by Spring Boot.

### Step 5: Configure the connection in `application.properties`

The project used:

``` properties
spring.data.redis.host=${REDIS_HOST}
spring.data.redis.port=${REDIS_PORT}
spring.data.redis.username=${REDIS_USERNAME:default}
spring.data.redis.password=${REDIS_PASSWORD}
spring.data.redis.ssl.enabled=true
```

Explanation:

  --------------------------------------------------------------------------
  Property                               Purpose
  -------------------------------------- -----------------------------------
  `spring.data.redis.host`               Redis server hostname

  `spring.data.redis.port`               Redis server port

  `spring.data.redis.username`           Redis username, commonly `default`

  `spring.data.redis.password`           Redis authentication password

  `spring.data.redis.ssl.enabled=true`   Enables TLS for the connection
  --------------------------------------------------------------------------

Use the exact TLS and connection requirements shown by your Upstash
database. The example reflects the configuration used in this project.

### Step 6: Tell Spring Cache to use Redis

``` properties
spring.cache.type=redis
spring.cache.redis.time-to-live=5m
spring.cache.redis.cache-null-values=false
spring.cache.redis.use-key-prefix=true
```

Explanation:

  ----------------------------------------------------------------------------------
  Property                                       Purpose
  ---------------------------------------------- -----------------------------------
  `spring.cache.type=redis`                      Select Redis as the Spring Cache
                                                 provider

  `spring.cache.redis.time-to-live=5m`           Default cache entry TTL of five
                                                 minutes

  `spring.cache.redis.cache-null-values=false`   Do not cache null results

  `spring.cache.redis.use-key-prefix=true`       Prefix keys with their cache name
  ----------------------------------------------------------------------------------

### Step 7: Configure key and value serialization

The Redis cache configuration used in the project:

``` java
@Configuration
public class RedisConfig {

    @Bean
    public RedisCacheConfiguration redisCacheConfiguration() {

        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(5))
                .disableCachingNullValues()
                .serializeKeysWith(
                        RedisSerializationContext.SerializationPair
                                .fromSerializer(new StringRedisSerializer())
                )
                .serializeValuesWith(
                        RedisSerializationContext.SerializationPair
                                .fromSerializer(RedisSerializer.json())
                );
    }
}
```

Imports:

``` java
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
```

What each part does:

-   `defaultCacheConfig()` creates a default Redis cache configuration.
-   `entryTtl(Duration.ofMinutes(5))` sets the cache entry TTL.
-   `disableCachingNullValues()` prevents null values from being cached.
-   `StringRedisSerializer()` serializes keys as strings.
-   `RedisSerializer.json()` serializes values as JSON and deserializes
    them when read.

The TTL and null-caching behavior is also specified in
`application.properties`. These settings are consistent in the project.
For a cleaner configuration, choose one clear source of truth for each
setting and verify the behavior after simplifying.

### Step 8: Keep the Spring Cache annotations

The service methods continue to use Spring Cache annotations:

``` java
@Cacheable(value = "products", key = "#productId")
public ProductResponse getProduct(String productId) {
    // Load from MySQL on a cache miss
}
```

``` java
@CachePut(value = "products", key = "#productId")
public ProductResponse updateProduct(
        String productId,
        UpdateProductRequest request) {
    // Update MySQL and return updated response
}
```

``` java
@CacheEvict(value = "products", key = "#productId")
public void deleteProduct(String productId) {
    // Delete from MySQL
}
```

The important point is that the service does not need to manually call
Redis commands. Spring's cache abstraction delegates the cache
operations to the configured Redis cache provider.

### Step 9: Configure and run from IntelliJ

1.  Ensure the environment variables are supplied to the Spring Boot run
    configuration.
2.  Verify that the host contains no `https://` prefix.
3.  Verify the Redis port, username, password, and TLS configuration
    against Upstash.
4.  Restart the application.
5.  Call a product GET endpoint.

If the connection is configured correctly, the first cache miss loads
the product from MySQL and stores the result in Redis.

### Step 10: Verify using Upstash Data Browser

In the Upstash dashboard:

1.  Open the `product-catalog-cache` database.
2.  Open its Data Browser.
3.  Inspect the keys after requesting a product.
4.  Look for a key using the configured cache name and product ID.

With the configured key prefix, a key may look like:

``` text
products::PROD101
```

The exact key depends on the cache name, key, and configuration.

Then call the same product endpoint again and inspect the Spring Boot
logs.

Expected behavior:

``` text
First GET:
Redis MISS
Hibernate SELECT executes
Product is stored in Redis

Second GET:
Redis HIT
No Hibernate SELECT for that product
```

### Step 11: Verify TTL and application restart

The project used a five-minute TTL.

Expected behavior:

1.  Request a product and populate Redis.
2.  Request the same product again immediately: no MySQL SELECT.
3.  Wait longer than five minutes.
4.  Request it again: the cache entry has expired, so MySQL is queried
    and Redis is repopulated.
5.  Populate another product and restart Spring Boot immediately.
6.  Request it again before the Redis TTL expires: the cached value can
    still be returned without a MySQL SELECT.

This was verified in the project.

**Why does the cache survive a Spring Boot restart?**

Because Redis is running independently of the Spring Boot application's
JVM. Restarting the application does not automatically delete Redis
keys.

The Redis entry still expires according to its TTL while the application
is stopped. Redis persistence and availability after a Redis service
restart are separate concerns and depend on the provider's configuration
and guarantees.

### Troubleshooting notes

  -----------------------------------------------------------------------
  Symptom                             Things to check
  ----------------------------------- -----------------------------------
  Cannot parse port number            Host may incorrectly contain
                                      `https://` or another URL component

  Authentication failure              Verify the Upstash username and
                                      password

  Connection timeout                  Verify host, port, network access,
                                      and provider status

  TLS/SSL error                       Verify the TLS setting required by
                                      the Upstash connection details

  Every request executes SQL          Check `spring.cache.type=redis`,
                                      cache annotations, cache key, and
                                      Redis connection

  SQL executes after waiting          The five-minute TTL may have
                                      expired

  Cache does not survive app restart  Check that Redis is actually being
                                      used, the key still exists, and the
                                      TTL has not elapsed

  JSON deserialization error          Check serializer compatibility and
                                      the type information expected by
                                      the cached value
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 9. Cache stampede, penetration, and avalanche

These three problems are common interview topics.

### Cache Stampede

**Definition:** Many concurrent requests try to load the same cache
entry after it expires.

Example:

-   `PROD101` expires.
-   Hundreds of requests arrive together.
-   Each request experiences a cache miss.
-   Many requests query MySQL for the same product.

Solutions:

-   Locking.
-   Synchronized cache loading.
-   Background refresh.
-   Stale-while-revalidate.

#### `sync = true`

We added this to the individual product read method:

``` java
@Cacheable(
        value = "products",
        key = "#productId",
        sync = true
)
public ProductResponse getProduct(String productId) {
    // Existing method implementation
}
```

`sync = true` asks the cache provider to synchronize concurrent loading
of the same key.

Important limitations:

-   Behavior depends on the cache provider.
-   It does not automatically guarantee a distributed lock across
    multiple application instances.
-   It does not replace understanding distributed locking.

### Cache Penetration

**Definition:** Requests repeatedly ask for data that does not exist in
the database.

Example:

``` text
GET /api/products/INVALID101
GET /api/products/INVALID101
GET /api/products/INVALID101
```

If null results are not cached, each request may reach MySQL.

Solutions:

-   Negative caching: cache a `NOT_FOUND` representation for a short
    duration.
-   Bloom Filter: quickly reject values that are definitely absent.
-   Input validation and request controls.

The project has `spring.cache.redis.cache-null-values=false`, so null
results are not cached. Negative caching would require an explicit
design; it is not automatically provided by that setting.

### Cache Avalanche

**Definition:** Many cache entries expire at approximately the same
time, or the cache becomes unavailable, causing a sudden increase in
database traffic.

Example:

-   Thousands of product keys expire together.
-   Many requests experience cache misses.
-   MySQL receives a sudden traffic spike.

Solutions:

-   TTL randomization.
-   Redis high availability and failover.
-   Rate limiting and controlled database fallback.
-   Background refresh where appropriate.

### Easy comparison

  -----------------------------------------------------------------------
  Problem                 What goes wrong?        Common solution
  ----------------------- ----------------------- -----------------------
  Stampede                Many requests load the  Locking, synchronized
                          same expired key        loading

  Penetration             Repeated requests for   Negative caching, Bloom
                          non-existing data       Filter

  Avalanche               Many keys expire or     TTL randomization, high
                          cache becomes           availability
                          unavailable             
  -----------------------------------------------------------------------

Memory hooks:

-   Stampede = one key, many simultaneous requests.
-   Penetration = non-existing data.
-   Avalanche = many keys affected together.

------------------------------------------------------------------------

## 10. Redis distributed locking --- theory only

A distributed lock coordinates access to a shared resource across
multiple application instances.

A simple Redis lock acquisition command:

``` redis
SET lock:product:PROD101 INSTANCE_A NX EX 30
```

  Part                     Meaning
  ------------------------ --------------------------------------------
  `lock:product:PROD101`   Lock key
  `INSTANCE_A`             Unique ownership token
  `NX`                     Set only if the key does not already exist
  `EX 30`                  Expire after 30 seconds

If Instance A acquires the lock, another instance cannot acquire the
same lock while it exists.

### Why expiry?

If the instance crashes, the lock should not remain forever. The expiry
allows the lock to be removed automatically.

### Why a unique token?

Suppose Instance A's lock expires while it is still working. Instance B
acquires a new lock. If A blindly deletes the lock when it finishes, it
could delete B's lock.

The safe release process checks that the stored token matches the
owner's token and deletes the key atomically, commonly with a Redis Lua
script.

For this learning project, understanding the concept is sufficient. A
full distributed lock implementation is not required.

------------------------------------------------------------------------

## 11. Local cache vs distributed cache

  -----------------------------------------------------------------------
  Feature                 Local cache             Distributed cache
  ----------------------- ----------------------- -----------------------
  Storage                 Application JVM         External cache service

  Example                 `ConcurrentHashMap`     Redis

  Shared between app      No                      Yes, if they use the
  instances                                       same Redis deployment

  App restart             Local entries are lost  Redis entries can
                                                  remain

  Memory                  Application memory      Redis server memory

  Coordination            Within one JVM          Across instances
                                                  through shared
                                                  infrastructure
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 12. Complete architecture

``` text
                         CLIENT / POSTMAN
                                |
                                v
                       PRODUCT CONTROLLER
                                |
                                v
                        PRODUCT SERVICE
                                |
                       Spring Cache layer
                                |
                    +-----------+-----------+
                    |                       |
                    v                       v
              UPSTASH REDIS              MYSQL
              External cache          Source of truth
                    |                       ^
                    |                       |
                    +---- Cache miss -------+
```

### Request flow

**Cache hit:**

``` text
Client
  -> ProductController
  -> ProductService
  -> Spring Cache
  -> Redis HIT
  -> Return ProductResponse
```

**Cache miss:**

``` text
Client
  -> ProductController
  -> ProductService
  -> Spring Cache
  -> Redis MISS
  -> MySQL query
  -> Map entity to ProductResponse
  -> Store response in Redis
  -> Return response
```

------------------------------------------------------------------------

## 13. Interview revision questions

  -----------------------------------------------------------------------
  Question                            Key answer
  ----------------------------------- -----------------------------------
  Why Redis instead of                Redis is external and can be shared
  `ConcurrentHashMap`?                by multiple application instances.

  What is cache-aside?                Application checks cache and loads
                                      from the database on a miss.

  What does `@Cacheable` do?          Returns a cached value on a hit;
                                      otherwise executes and caches the
                                      result.

  What does `@CachePut` do?           Always executes the method and
                                      updates the cache with its result.

  What does `@CacheEvict` do?         Removes one or more cache entries.

  What is TTL?                        How long a cache entry remains
                                      valid.

  Does TTL guarantee consistency?     No. It limits cache lifetime but
                                      does not synchronize database
                                      changes.

  Why use `ConcurrentHashMap`?        It supports concurrent access to a
                                      local map.

  Why cache a response DTO?           Cache the API representation
                                      without storing persistence entity
                                      behavior and relationships.

  What is serialization?              Converting an object into a format
                                      that can be stored and
                                      reconstructed.

  Why use Redis key prefixes?         Separate entries by cache name and
                                      reduce key collisions.

  What is cache stampede?             Many requests load the same expired
                                      key simultaneously.

  What is cache penetration?          Repeated requests for data that
                                      does not exist.

  What is cache avalanche?            Many cache entries expire or cache
                                      availability is lost together.

  What is a distributed lock?         A coordination mechanism shared
                                      across application instances.

  What does `sync = true` do?         Requests synchronized cache loading
                                      for a key, subject to provider
                                      behavior.

  Does Redis replace MySQL?           Not in this design; MySQL remains
                                      the source of truth.

  Does restarting Spring Boot clear   No, not automatically. Redis runs
  Redis?                              independently of the application's
                                      JVM.
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 14. Final project checklist

### Application and caching

-   [x] Product entity, DTOs, repository, service, controller
-   [x] CRUD APIs and validation
-   [x] Manual cache with `ConcurrentHashMap`
-   [x] Manual TTL and lazy expiration
-   [x] Spring Cache dependency and `@EnableCaching`
-   [x] `@Cacheable`
-   [x] `@CachePut`
-   [x] `@CacheEvict`
-   [x] `@Caching`
-   [x] Individual product cache
-   [x] Product list cache
-   [x] Cache invalidation strategy
-   [x] `sync = true` on `getProduct`

### Redis and Upstash

-   [x] Created hosted Upstash Redis database
-   [x] Retrieved Redis connection details
-   [x] Configured environment variables
-   [x] Added Spring Data Redis dependency
-   [x] Configured Redis host, port, username, password, and TLS
-   [x] Selected Redis as the Spring Cache provider
-   [x] Configured five-minute TTL
-   [x] Configured string key serialization
-   [x] Configured JSON value serialization
-   [x] Verified keys in Upstash Data Browser
-   [x] Verified cache hits through absence of repeated SQL queries
-   [x] Verified TTL expiration
-   [x] Verified cache survival after Spring Boot restart

------------------------------------------------------------------------

## 15. Key takeaways to remember

1.  **MySQL is the source of truth; Redis is the cache.**
2.  **Cache-aside:** check Redis first, query MySQL on a miss, then
    populate Redis.
3.  **`@Cacheable`:** check and populate.
4.  **`@CachePut`:** always execute and update cache.
5.  **`@CacheEvict`:** remove stale entries.
6.  **TTL:** limits how long entries remain valid; it does not guarantee
    consistency.
7.  **Redis is external to the JVM:** multiple application instances can
    share it.
8.  **Serialization:** converts Java values into a representation Redis
    can store.
9.  **Stampede:** same key, many requests.
10. **Penetration:** non-existing data.
11. **Avalanche:** many keys expire or cache availability is lost
    together.
12. **Upstash:** hosted Redis, so a local Redis installation or Docker
    is not required for this project.

**Project outcome:** You built and verified a Spring Boot application
using MySQL as its persistent database and Upstash Redis as its external
cache, with Spring Cache managing cache reads, updates, eviction,
serialization, and expiration.
