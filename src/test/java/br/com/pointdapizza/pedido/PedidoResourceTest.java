package br.com.pointdapizza.pedido;

import br.com.pointdapizza.TestSeedHelper;
import br.com.pointdapizza.auth.entity.RoleUsuario;
import br.com.pointdapizza.auth.entity.Usuario;
import br.com.pointdapizza.pedido.entity.Pedido;
import io.quarkus.elytron.security.common.BcryptUtil;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.core.HttpHeaders;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
class PedidoResourceTest {

    @Inject
    TestSeedHelper testSeedHelper;

    @BeforeEach
    void prepararDados() {
        testSeedHelper.garantirDadosBase();
    }

    @Test
    void deveCriarPedidoRecalculandoPrecosNoServidorERespeitandoIdempotencyKey() {
        String idempotencyKey = "pedido-test-" + UUID.randomUUID();
        String payload = """
            {
              "clienteNome": "Carlos Mendes",
              "clienteTelefone": "(85) 99999-1122",
              "tipoEntrega": "entrega",
              "endereco": "Rua das Flores, 120 - Aldeota",
              "complemento": "Apto 202",
              "formaPagamento": "Dinheiro",
              "trocoPara": 100.0,
              "itens": [
                {
                  "produtoId": "prod-trad-1",
                  "nome": "Nome Adulterado",
                  "quantidade": 2,
                  "tamanhoId": "G",
                  "tamanhoNome": "Tamanho Adulterado",
                  "bordaId": "requeijao",
                  "bordaNome": "Borda Adulterada",
                  "observacao": "Sem cebola",
                  "precoUnitario": 0.01,
                  "total": 0.02
                },
                {
                  "produtoId": "prod-beb-2",
                  "nome": "Refri",
                  "quantidade": 1,
                  "precoUnitario": 0.01,
                  "total": 0.01
                }
              ],
              "total": 0.03
            }
            """;

        var primeiraResposta = given()
            .contentType(ContentType.JSON)
            .header("Idempotency-Key", idempotencyKey)
            .body(payload)
            .when().post("/api/pedidos")
            .then()
            .statusCode(201)
            .body("id", notNullValue())
            .body("numero", startsWith("#"))
            .body("cliente", equalTo("Carlos Mendes"))
            .body("telefone", equalTo("(85) 99999-1122"))
            .body("tipoEntrega", equalTo("entrega"))
            .body("endereco", equalTo("Rua das Flores, 120 - Aldeota"))
            .body("formaPagamento", equalTo("Dinheiro"))
            .body("trocoPara", equalTo(100.0f))
            .body("total", equalTo(82.8f))
            .body("status", equalTo("recebido"))
            .body("criadoEm", notNullValue())
            .body("itens", hasSize(2))
            .body("itens[0].nome", equalTo("Pizza Calabresa Acebolada"))
            .body("itens[0].quantidade", equalTo(2))
            .body("itens[0].opcoes", contains("Tamanho: Grande (G)", "Borda: Requeijão", "Obs: Sem cebola"))
            .body("itens[1].nome", equalTo("Refrigerante 2 Litros"))
            .body("itens[1].quantidade", equalTo(1))
            .body("itens[1].opcoes", hasSize(0))
            .extract();

        String pedidoId = primeiraResposta.path("id");
        String pedidoNumero = primeiraResposta.path("numero");

        given()
            .contentType(ContentType.JSON)
            .header("Idempotency-Key", idempotencyKey)
            .body(payload)
            .when().post("/api/pedidos")
            .then()
            .statusCode(201)
            .body("id", equalTo(pedidoId))
            .body("numero", equalTo(pedidoNumero))
            .body("total", equalTo(82.8f));

        assertEquals(1L, Pedido.count("idempotencyKey", idempotencyKey));
    }

    @Test
    void deveRetornarErroPadraoQuandoIdempotencyKeyAusente() {
        String payload = """
            {
              "clienteNome": "Ana Paula",
              "clienteTelefone": "(85) 98888-0000",
              "tipoEntrega": "retirada",
              "formaPagamento": "Pix",
              "itens": [
                {
                  "produtoId": "prod-beb-1",
                  "quantidade": 1
                }
              ]
            }
            """;

        given()
            .contentType(ContentType.JSON)
            .body(payload)
            .when().post("/api/pedidos")
            .then()
            .statusCode(400)
            .body("mensagem", notNullValue())
            .body("campos[0].campo", equalTo("Idempotency-Key"));
    }

    @Test
    void deveRetornarErroPadraoQuandoValidacaoFalhar() {
        String payload = """
            {
              "clienteNome": "",
              "clienteTelefone": "",
              "tipoEntrega": "drone",
              "formaPagamento": "",
              "itens": []
            }
            """;

        given()
            .contentType(ContentType.JSON)
            .header("Idempotency-Key", "invalid-" + UUID.randomUUID())
            .body(payload)
            .when().post("/api/pedidos")
            .then()
            .statusCode(400)
            .body("mensagem", notNullValue())
            .body("campos", hasSize(greaterThanOrEqualTo(3)));
    }

    @Test
    void deveListarTodosOsPedidosDoUsuarioLogado() {
        String sufixo = UUID.randomUUID().toString().substring(0, 8);
        String emailUsuario1 = "cliente1-" + sufixo + "@pointdapizza.com";
        String emailUsuario2 = "cliente2-" + sufixo + "@pointdapizza.com";

        UUID usuario1Id = criarUsuario("Cliente Um", emailUsuario1, RoleUsuario.USER, null);
        criarUsuario("Cliente Dois", emailUsuario2, RoleUsuario.USER, null);

        String tokenUsuario1 = fazerLogin(emailUsuario1);
        String tokenUsuario2 = fazerLogin(emailUsuario2);

        String pedidoRecebidoId = criarPedidoSimples(tokenUsuario1, "Cliente Um");
        String pedidoEmProducaoId = criarPedidoSimples(tokenUsuario1, "Cliente Um");
        String pedidoACaminhoId = criarPedidoSimples(tokenUsuario1, "Cliente Um");
        String pedidoEntregueId = criarPedidoSimples(tokenUsuario1, "Cliente Um");
        String pedidoCanceladoId = criarPedidoSimples(tokenUsuario1, "Cliente Um");
        String pedidoOutroUsuarioId = criarPedidoSimples(tokenUsuario2, "Cliente Dois");

        atualizarStatusPedido(UUID.fromString(pedidoEmProducaoId), "em-producao");
        atualizarStatusPedido(UUID.fromString(pedidoACaminhoId), "a-caminho");
        atualizarStatusPedido(UUID.fromString(pedidoEntregueId), "entregue");
        atualizarStatusPedido(UUID.fromString(pedidoCanceladoId), "cancelado");

        given()
            .when().get("/api/pedidos")
            .then()
            .statusCode(401)
            .body("mensagem", notNullValue());

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer token-invalido")
            .when().get("/api/pedidos")
            .then()
            .statusCode(401)
            .body("mensagem", notNullValue());

        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenUsuario1)
            .when().get("/api/pedidos")
            .then()
            .statusCode(200)
            .body("$", hasSize(5))
            .body("id", containsInAnyOrder(
                pedidoRecebidoId,
                pedidoEmProducaoId,
                pedidoACaminhoId,
                pedidoEntregueId,
                pedidoCanceladoId
            ))
            .body("id", not(hasItem(pedidoOutroUsuarioId)))
            .body("usuarioId", everyItem(equalTo(usuario1Id.toString())))
            .body("itens[0]", hasSize(1));
    }

    @Test
    void devePermitirApenasAdminListarPedidosDoDiaAtualEFiltrarPorDataEStatus() {
        String sufixo = UUID.randomUUID().toString().substring(0, 8);
        String emailAdmin = "admin-" + sufixo + "@pointdapizza.com";
        String emailClienteA = "clientea-" + sufixo + "@pointdapizza.com";
        String emailClienteB = "clienteb-" + sufixo + "@pointdapizza.com";
        String emailPrestador = "prestador-" + sufixo + "@pointdapizza.com";

        UUID adminId = criarUsuario("Admin Pedidos", emailAdmin, RoleUsuario.ADMIN, null);
        criarUsuario("Cliente A", emailClienteA, RoleUsuario.USER, null);
        criarUsuario("Cliente B", emailClienteB, RoleUsuario.USER, null);
        criarUsuario("Prestador Pedidos", emailPrestador, RoleUsuario.PRESTADOR, adminId);

        String tokenAdmin = fazerLogin(emailAdmin);
        String tokenClienteA = fazerLogin(emailClienteA);
        String tokenClienteB = fazerLogin(emailClienteB);
        String tokenPrestador = fazerLogin(emailPrestador);

        ZoneId zoneId = ZoneId.of("America/Sao_Paulo");
        LocalDate dataPassada = LocalDate.now(zoneId).minusDays(3);
        OffsetDateTime horarioPassado = dataPassada.atTime(19, 30).atZone(zoneId).toOffsetDateTime();

        String pedidoHojeRecebido = criarPedidoSimples(tokenClienteA, "Cliente A");
        String pedidoHojeEntregue = criarPedidoSimples(tokenClienteA, "Cliente A");
        String pedidoHojeOutroUsuario = criarPedidoSimples(tokenClienteB, "Cliente B");
        String pedidoHojeAnonimo = criarPedidoSimples(null, "Visitante");
        String pedidoOutroDiaRecebido = criarPedidoSimples(tokenClienteA, "Cliente A");
        String pedidoOutroDiaCancelado = criarPedidoSimples(tokenClienteB, "Cliente B");

        atualizarStatusPedido(UUID.fromString(pedidoHojeEntregue), "entregue");
        atualizarDataPedido(UUID.fromString(pedidoOutroDiaRecebido), horarioPassado);
        atualizarStatusEDataPedido(UUID.fromString(pedidoOutroDiaCancelado), "cancelado", horarioPassado);

        // Sem token -> 401
        given()
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(401)
            .body("mensagem", notNullValue());

        // Usuario comum -> 403
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenClienteA)
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(403)
            .body("mensagem", notNullValue());

        // Prestador -> 403
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPrestador)
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(403)
            .body("mensagem", notNullValue());

        // Admin sem filtros -> lista todos os pedidos do dia atual (e nao inclui de outro dia)
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdmin)
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(200)
            .body("id", hasItems(pedidoHojeRecebido, pedidoHojeEntregue, pedidoHojeOutroUsuario, pedidoHojeAnonimo))
            .body("id", not(hasItem(pedidoOutroDiaRecebido)))
            .body("id", not(hasItem(pedidoOutroDiaCancelado)));

        // Admin filtrando por status (no dia atual por padrao)
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdmin)
            .queryParam("status", "entregue")
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(200)
            .body("id", hasItem(pedidoHojeEntregue))
            .body("id", not(hasItem(pedidoHojeRecebido)))
            .body("status", everyItem(equalTo("entregue")));

        // Admin filtrando por data passada
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdmin)
            .queryParam("data", dataPassada.toString())
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(200)
            .body("$", hasSize(2))
            .body("id", containsInAnyOrder(pedidoOutroDiaRecebido, pedidoOutroDiaCancelado));

        // Admin filtrando por data passada + status
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdmin)
            .queryParam("data", dataPassada.toString())
            .queryParam("status", "cancelado")
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(200)
            .body("$", hasSize(1))
            .body("id", contains(pedidoOutroDiaCancelado))
            .body("status", everyItem(equalTo("cancelado")));

        // Admin com data invalida -> 400
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdmin)
            .queryParam("data", "22-12-2026")
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(400)
            .body("mensagem", notNullValue())
            .body("campos[0].campo", equalTo("data"));

        // Admin com status invalido -> 400
        given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdmin)
            .queryParam("status", "desconhecido")
            .when().get("/api/admin/pedidos")
            .then()
            .statusCode(400)
            .body("mensagem", notNullValue())
            .body("campos[0].campo", equalTo("status"));
    }

    private String criarPedidoSimples(String token, String clienteNome) {
        String payload = """
            {
              "clienteNome": "%s",
              "clienteTelefone": "(85) 98888-1111",
              "tipoEntrega": "retirada",
              "formaPagamento": "Pix",
              "itens": [
                {
                  "produtoId": "prod-beb-1",
                  "quantidade": 1
                }
              ]
            }
            """.formatted(clienteNome);

        var spec = given()
            .contentType(ContentType.JSON)
            .header("Idempotency-Key", "pedido-list-" + UUID.randomUUID())
            .body(payload);

        if (token != null) {
            spec = spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }

        return spec
            .when().post("/api/pedidos")
            .then()
            .statusCode(201)
            .extract().path("id");
    }

    private String fazerLogin(String email) {
        String payload = """
            {
              "email": "%s",
              "senha": "SenhaTeste123"
            }
            """.formatted(email);

        return given()
            .contentType(ContentType.JSON)
            .body(payload)
            .when().post("/api/auth/login")
            .then()
            .statusCode(200)
            .extract().path("token");
    }

    @Transactional
    UUID criarUsuario(String nome, String email, RoleUsuario role, UUID adminId) {
        Usuario u = new Usuario();
        u.nome = nome;
        u.email = email;
        u.senhaHash = BcryptUtil.bcryptHash("SenhaTeste123");
        u.role = role;
        u.ativo = true;
        if (adminId != null) {
            u.cadastradoPorAdmin = Usuario.findById(adminId);
        }
        u.persistAndFlush();
        return u.id;
    }

    @Transactional
    void atualizarStatusPedido(UUID pedidoId, String novoStatus) {
        Pedido pedido = Pedido.findById(pedidoId);
        pedido.status = novoStatus;
        pedido.persistAndFlush();
    }

    @Transactional
    void atualizarDataPedido(UUID pedidoId, OffsetDateTime novaData) {
        Pedido pedido = Pedido.findById(pedidoId);
        pedido.criadoEm = novaData;
        pedido.persistAndFlush();
    }

    @Transactional
    void atualizarStatusEDataPedido(UUID pedidoId, String novoStatus, OffsetDateTime novaData) {
        Pedido pedido = Pedido.findById(pedidoId);
        pedido.status = novoStatus;
        pedido.criadoEm = novaData;
        pedido.persistAndFlush();
    }
}
