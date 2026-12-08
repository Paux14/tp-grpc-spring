# Boutique gRPC avec Spring Boot 4.2

Quatre projets Maven :

| Projet | Rôle | Port |
|---|---|---|
| `shop-proto` | Contrats `.proto` compilés en jar | |
| `catalog-service` | Produits | 9091 |
| `inventory-service` | Stock | 9092 |
| `order-service` | Commandes, client des deux autres | 9093 |

## Construire et tester

```bash
mvn install
```

Le `pom.xml` racine enchaîne les quatre projets. Chacun se construit aussi seul, à condition que `shop-proto` ait été installé avant (`mvn install` dans `shop-proto`). Une modification de contrat se republie par un nouveau `mvn install` de `shop-proto`, sans toucher au code des services.

Les tests d'intégration (`*IT`, lancés par `mvn verify`) utilisent le transport in-process de Spring gRPC (`@AutoConfigureTestGrpcTransport`) : aucun port n'est ouvert. Les tests de `order-service` remplacent le catalogue et le stock par des faux services enregistrés dans le même contexte.

## Démarrer

```bash
java -jar catalog-service/target/catalog-service-1.0.0.jar
java -jar inventory-service/target/inventory-service-1.0.0.jar
java -jar order-service/target/order-service-1.0.0.jar
```

Paramètres utiles :

| Propriété | Service | Défaut |
|---|---|---|
| `catalog.simulated-latency` | catalog | `0s` |
| `order.remote-call-timeout` | order | `2s` |
| `spring.grpc.client.channel.catalog.target` | order | `localhost:9091` |
| `spring.grpc.client.channel.inventory.target` | order | `localhost:9092` |

## Choix de conception

Les montants sont des `Money` (`currency_code` + `amount_cents` en `int64`). Les erreurs venant d'un autre service gardent leur code ; la description est préfixée par le service en cause et le trailer `x-error-source` le donne aussi. Dans le flux `PlaceOrders`, chaque résultat porte l'index de la commande et soit la commande, soit un `OrderError` (code, message, source).

Une commande vérifie d'abord tous les produits, puis réserve ligne par ligne. Si une réservation échoue, les réservations déjà faites sont annulées par `InventoryService/Release` avant de renvoyer l'erreur. Côté stock, la vérification et la décrémentation se font dans un seul `ConcurrentHashMap.compute`, ce qui empêche un stock négatif sous concurrence.

## Recette avec grpcurl

```bash
grpcurl -plaintext localhost:9091 list
grpcurl -plaintext localhost:9092 list
grpcurl -plaintext localhost:9093 list

grpcurl -plaintext -d '{"category":"CATEGORY_BOOK"}' localhost:9091 shop.catalog.v1.CatalogService/ListProducts

grpcurl -plaintext -d @ localhost:9092 shop.inventory.v1.InventoryService/Restock <<JSON
{"sku":"ELEC-002","quantity":5}
{"sku":"ELEC-002","quantity":3}
{"sku":"NEW-001","quantity":7}
JSON

grpcurl -plaintext -d '{"customer_id":"c1","lines":[{"sku":"BOOK-001","quantity":2},{"sku":"ELEC-001","quantity":1}]}' localhost:9093 shop.order.v1.OrderService/CreateOrder
grpcurl -plaintext -d '{"sku":"BOOK-001"}' localhost:9092 shop.inventory.v1.InventoryService/GetStock

grpcurl -plaintext -d '{"order_id":"<id renvoyé au scénario 4>"}' localhost:9093 shop.order.v1.OrderService/GetOrder

grpcurl -plaintext -d '{"customer_id":"c1","lines":[{"sku":"XXX-999","quantity":1}]}' localhost:9093 shop.order.v1.OrderService/CreateOrder

grpcurl -plaintext -d '{"customer_id":"c1","lines":[{"sku":"BOOK-001","quantity":1},{"sku":"BOOK-002","quantity":5}]}' localhost:9093 shop.order.v1.OrderService/CreateOrder

grpcurl -plaintext -d '{"customer_id":"c1"}' localhost:9093 shop.order.v1.OrderService/CreateOrder

grpcurl -plaintext -d @ localhost:9093 shop.order.v1.OrderService/PlaceOrders <<JSON
{"customer_id":"c1","lines":[{"sku":"CLOT-001","quantity":1}]}
{"customer_id":"c1"}
{"customer_id":"c1","lines":[{"sku":"ELEC-002","quantity":1}]}
JSON
```

Scénario 10 : arrêter `catalog-service` puis relancer la commande du scénario 4 (`UNAVAILABLE`).
Scénario 11 : relancer le catalogue avec `--catalog.simulated-latency=3s` puis commander (`DEADLINE_EXCEEDED` après environ 2 s).

Résultats obtenus en exécutant la recette sur les trois services démarrés :

| # | Résultat |
|---|---|
| 1 | `CatalogService`, `InventoryService`, `OrderService` découverts par réflexion |
| 2 | 2 produits : BOOK-001, BOOK-002 |
| 3 | 3 lignes, 15 unités, ELEC-002 = 8, NEW-001 = 7 |
| 4 | total 15570 centimes EUR, stock BOOK-001 = 8 |
| 5 | commande identique |
| 6 | `NOT_FOUND`, source `catalog-service` |
| 7 | `FAILED_PRECONDITION`, source `inventory-service`, stock BOOK-001 = 8 |
| 8 | `INVALID_ARGUMENT`, source `order-service` |
| 9 | succès, erreur `INVALID_ARGUMENT`, succès |
| 10 | `UNAVAILABLE`, source `catalog-service` |
| 11 | `DEADLINE_EXCEEDED` après 1,9999 s, source `catalog-service` |
