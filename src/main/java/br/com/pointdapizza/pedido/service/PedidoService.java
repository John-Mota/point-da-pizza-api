package br.com.pointdapizza.pedido.service;

import br.com.pointdapizza.auth.entity.RoleUsuario;
import br.com.pointdapizza.auth.entity.Usuario;
import br.com.pointdapizza.cardapio.entity.Produto;
import br.com.pointdapizza.cardapio.entity.ProdutoBorda;
import br.com.pointdapizza.cardapio.entity.ProdutoTamanho;
import br.com.pointdapizza.pedido.dto.request.PedidoItemRequestDto;
import br.com.pointdapizza.pedido.dto.request.PedidoNovoRequestDto;
import br.com.pointdapizza.pedido.dto.response.PedidoCriadoResponseDto;
import br.com.pointdapizza.pedido.dto.response.PedidoItemCriadoDto;
import br.com.pointdapizza.pedido.dto.response.PedidoResponseDto;
import br.com.pointdapizza.pedido.entity.Pedido;
import br.com.pointdapizza.pedido.entity.PedidoItem;
import br.com.pointdapizza.pedido.exception.PedidoException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class PedidoService {

    private static final Set<String> STATUS_VALIDOS = Set.of(
        "recebido",
        "em-producao",
        "a-caminho",
        "entregue",
        "cancelado"
    );

    @Inject
    EntityManager entityManager;

    @ConfigProperty(name = "pointdapizza.timezone", defaultValue = "America/Sao_Paulo")
    String timezone;

    @Transactional
    public PedidoCriadoResponseDto criarPedido(
        String idempotencyKey,
        PedidoNovoRequestDto request,
        UUID usuarioId
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw PedidoException.campoInvalido(
                "O cabeçalho Idempotency-Key é obrigatório.",
                "Idempotency-Key",
                "Informe uma chave de idempotência válida."
            );
        }

        String chaveNormalizada = idempotencyKey.trim();
        if (chaveNormalizada.length() > 100) {
            throw PedidoException.campoInvalido(
                "O cabeçalho Idempotency-Key deve ter no máximo 100 caracteres.",
                "Idempotency-Key",
                "Máximo de 100 caracteres."
            );
        }

        Pedido pedidoExistente = Pedido.find("idempotencyKey", chaveNormalizada).firstResult();
        if (pedidoExistente != null) {
            return mapearResposta(pedidoExistente);
        }

        if (request == null) {
            throw PedidoException.requisicaoInvalida("Informe os dados do pedido.");
        }

        String tipoEntrega = request.tipoEntrega().trim();
        String endereco = trimToNull(request.endereco());
        if ("entrega".equals(tipoEntrega) && endereco == null) {
            throw PedidoException.campoInvalido(
                "Informe o endereço para entrega.",
                "endereco",
                "O endereço é obrigatório para pedidos de entrega."
            );
        }

        Pedido pedido = new Pedido();
        pedido.idempotencyKey = chaveNormalizada;
        pedido.clienteNome = request.clienteNome().trim();
        pedido.clienteTelefone = request.clienteTelefone().trim();
        pedido.tipoEntrega = tipoEntrega;
        pedido.endereco = endereco;
        pedido.complemento = trimToNull(request.complemento());
        pedido.formaPagamento = request.formaPagamento().trim();
        pedido.trocoPara = request.trocoPara() != null
            ? request.trocoPara().setScale(2, RoundingMode.HALF_UP)
            : null;
        pedido.status = "recebido";

        if (usuarioId != null) {
            pedido.usuario = Usuario.findById(usuarioId);
        }

        BigDecimal totalPedido = BigDecimal.ZERO;
        List<PedidoItemRequestDto> itensReq = request.itens();

        for (int i = 0; i < itensReq.size(); i++) {
            PedidoItemRequestDto itemReq = itensReq.get(i);
            Produto produto = Produto.findById(itemReq.produtoId().trim());
            if (produto == null) {
                throw PedidoException.campoInvalido(
                    "Produto não encontrado: " + itemReq.produtoId(),
                    "itens",
                    "Produto não encontrado: " + itemReq.produtoId()
                );
            }
            if (!produto.disponivel) {
                throw PedidoException.campoInvalido(
                    "O produto '" + produto.nome + "' está indisponível no momento.",
                    "itens",
                    "O produto '" + produto.nome + "' está indisponível no momento."
                );
            }

            BigDecimal precoBase;
            String tamanhoId = null;
            String tamanhoNome = null;
            String tamanhoReq = trimToNull(itemReq.tamanhoId());
            if (tamanhoReq != null) {
                ProdutoTamanho tamanho = ProdutoTamanho
                    .find("produto.id = ?1 AND codigo = ?2", produto.id, tamanhoReq)
                    .firstResult();
                if (tamanho == null) {
                    throw PedidoException.campoInvalido(
                        "Tamanho inválido para o produto " + produto.nome + ".",
                        "itens",
                        "Tamanho '" + tamanhoReq + "' não encontrado para " + produto.nome + "."
                    );
                }
                precoBase = tamanho.preco;
                tamanhoId = tamanho.codigo;
                tamanhoNome = tamanho.nome;
            } else {
                precoBase = produto.preco;
            }

            BigDecimal acrescimoBorda = BigDecimal.ZERO;
            String bordaId = null;
            String bordaNome = null;
            String bordaReq = trimToNull(itemReq.bordaId());
            if (bordaReq != null) {
                ProdutoBorda borda = ProdutoBorda
                    .find("produto.id = ?1 AND codigo = ?2", produto.id, bordaReq)
                    .firstResult();
                if (borda == null) {
                    throw PedidoException.campoInvalido(
                        "Borda inválida para o produto " + produto.nome + ".",
                        "itens",
                        "Borda '" + bordaReq + "' não encontrada para " + produto.nome + "."
                    );
                }
                acrescimoBorda = borda.acrescimo;
                bordaId = borda.codigo;
                bordaNome = borda.nome;
            }

            BigDecimal precoUnitario = precoBase
                .add(acrescimoBorda)
                .setScale(2, RoundingMode.HALF_UP);
            BigDecimal totalItem = precoUnitario
                .multiply(BigDecimal.valueOf(itemReq.quantidade()))
                .setScale(2, RoundingMode.HALF_UP);

            PedidoItem pedidoItem = new PedidoItem();
            pedidoItem.pedido = pedido;
            pedidoItem.produto = produto;
            pedidoItem.nome = produto.nome;
            pedidoItem.quantidade = itemReq.quantidade();
            pedidoItem.tamanhoId = tamanhoId;
            pedidoItem.tamanhoNome = tamanhoNome;
            pedidoItem.bordaId = bordaId;
            pedidoItem.bordaNome = bordaNome;
            pedidoItem.observacao = trimToNull(itemReq.observacao());
            pedidoItem.precoUnitario = precoUnitario;
            pedidoItem.total = totalItem;
            pedidoItem.ordem = (short) (i + 1);

            pedido.itens.add(pedidoItem);
            totalPedido = totalPedido.add(totalItem);
        }

        pedido.total = totalPedido.setScale(2, RoundingMode.HALF_UP);
        pedido.persistAndFlush();

        return mapearResposta(pedido);
    }

    @Transactional
    public List<PedidoResponseDto> listarPedidosDoUsuario(UUID usuarioId) {
        validarUsuarioAtivo(usuarioId);

        List<Pedido> pedidos = entityManager.createQuery(
            """
            SELECT DISTINCT p
            FROM Pedido p
            LEFT JOIN FETCH p.itens
            LEFT JOIN FETCH p.usuario
            WHERE p.usuario.id = :usuarioId
            ORDER BY p.criadoEm DESC, p.numeroSequencial DESC
            """,
            Pedido.class
        )
            .setParameter("usuarioId", usuarioId)
            .getResultList();

        return pedidos.stream()
            .map(this::mapearPedidoResponse)
            .toList();
    }

    @Transactional
    public List<PedidoResponseDto> listarTodosPedidosAdmin(
        UUID adminId,
        LocalDate dataFiltro,
        String statusFiltro
    ) {
        Usuario admin = validarUsuarioAtivo(adminId);
        if (admin.role != RoleUsuario.ADMIN) {
            throw PedidoException.permissaoNegada("Apenas administradores podem listar todos os pedidos.");
        }

        String statusNormalizado = trimToNull(statusFiltro);
        if (statusNormalizado != null) {
            statusNormalizado = statusNormalizado.toLowerCase(Locale.ROOT);
            if (!STATUS_VALIDOS.contains(statusNormalizado)) {
                throw PedidoException.campoInvalido(
                    "Status de pedido inválido: " + statusFiltro,
                    "status",
                    "Valores permitidos: recebido, em-producao, a-caminho, entregue, cancelado."
                );
            }
        }

        ZoneId zoneId = ZoneId.of(timezone);
        LocalDate diaAlvo = dataFiltro != null ? dataFiltro : LocalDate.now(zoneId);
        OffsetDateTime inicioDia = diaAlvo.atStartOfDay(zoneId).toOffsetDateTime();
        OffsetDateTime fimDia = diaAlvo.plusDays(1).atStartOfDay(zoneId).toOffsetDateTime();

        String jpql = statusNormalizado != null
            ? """
              SELECT DISTINCT p
              FROM Pedido p
              LEFT JOIN FETCH p.itens
              LEFT JOIN FETCH p.usuario
              WHERE p.criadoEm >= :inicioDia
                AND p.criadoEm < :fimDia
                AND p.status = :status
              ORDER BY p.criadoEm DESC, p.numeroSequencial DESC
              """
            : """
              SELECT DISTINCT p
              FROM Pedido p
              LEFT JOIN FETCH p.itens
              LEFT JOIN FETCH p.usuario
              WHERE p.criadoEm >= :inicioDia
                AND p.criadoEm < :fimDia
              ORDER BY p.criadoEm DESC, p.numeroSequencial DESC
              """;

        TypedQuery<Pedido> query = entityManager.createQuery(jpql, Pedido.class)
            .setParameter("inicioDia", inicioDia)
            .setParameter("fimDia", fimDia);

        if (statusNormalizado != null) {
            query.setParameter("status", statusNormalizado);
        }

        return query.getResultList().stream()
            .map(this::mapearPedidoResponse)
            .toList();
    }

    private Usuario validarUsuarioAtivo(UUID usuarioId) {
        if (usuarioId == null) {
            throw PedidoException.naoAutorizado("Autenticação obrigatória para acessar os pedidos.");
        }
        Usuario usuario = Usuario.findById(usuarioId);
        if (usuario == null || !usuario.ativo) {
            throw PedidoException.naoAutorizado("Usuário não autenticado ou inativo.");
        }
        return usuario;
    }

    private PedidoCriadoResponseDto mapearResposta(Pedido pedido) {
        return new PedidoCriadoResponseDto(
            pedido.id,
            pedido.numero,
            pedido.clienteNome,
            pedido.clienteTelefone,
            pedido.tipoEntrega,
            pedido.endereco,
            pedido.formaPagamento,
            pedido.trocoPara,
            mapearItens(pedido),
            pedido.total,
            pedido.status,
            pedido.criadoEm
        );
    }

    private PedidoResponseDto mapearPedidoResponse(Pedido pedido) {
        return new PedidoResponseDto(
            pedido.id,
            pedido.numero,
            pedido.usuario != null ? pedido.usuario.id : null,
            pedido.clienteNome,
            pedido.clienteTelefone,
            pedido.tipoEntrega,
            pedido.endereco,
            pedido.complemento,
            pedido.formaPagamento,
            pedido.trocoPara,
            mapearItens(pedido),
            pedido.total,
            pedido.status,
            pedido.criadoEm
        );
    }

    private List<PedidoItemCriadoDto> mapearItens(Pedido pedido) {
        return pedido.itens.stream()
            .sorted(Comparator.comparing(item -> item.ordem))
            .map(item -> {
                List<String> opcoes = new ArrayList<>();
                if (item.tamanhoNome != null && !item.tamanhoNome.isBlank()) {
                    opcoes.add("Tamanho: " + item.tamanhoNome);
                }
                if (item.bordaNome != null && !item.bordaNome.isBlank()) {
                    opcoes.add("Borda: " + item.bordaNome);
                }
                if (item.observacao != null && !item.observacao.isBlank()) {
                    opcoes.add("Obs: " + item.observacao);
                }
                return new PedidoItemCriadoDto(item.nome, item.quantidade, opcoes);
            })
            .toList();
    }

    private String trimToNull(String valor) {
        if (valor == null) {
            return null;
        }
        String trimmed = valor.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
