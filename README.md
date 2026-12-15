# Aurral Android · 0.9.1-dev

Cliente Android experimental em Kotlin, Jetpack Compose e Media3. Baseado no [contrato da API v2 do Aurral 3.4.0](https://github.com/lklynet/aurral/blob/v3.4.0/docs/src/content/docs/api/app-contract.mdx), tag `1c8d4f464a1481f2b2d695253c788f8a82610180`. Este projeto é independente do servidor.

## Novidades da versão 0.9.1

Em Conta → Armazenamento, escolha 64, 96, 128 ou 192 kbps. A taxa padrão é 96 kbps. Com Economizar espaço ligado, a taxa vale para novos downloads. A ação de compactar arquivos existentes usa a taxa selecionada independentemente do botão. Para aumentar a qualidade, remova a cópia e baixe a partir do original.

O novo leitor de FLAC aceita áudio mono e estéreo de até 24 bits, inclusive 88,2, 96, 176,4 e 192 kHz. Use Conta → Armazenamento → Compactar downloads atuais para repetir a conversão. O relatório informa o número de arquivos convertidos, espaço liberado e motivos de arquivos ignorados.

A seta dentro de um círculo indica disponibilidade local. Deslize o miniplayer para cima e use o cabeçalho do player para abrir a fila ou voltar.

Este aplicativo usa jFLAC 1.5.2, sob LGPL. O código-fonte da biblioteca, com avisos de direitos autorais, e a licença estão em app/src/main/assets/licenses. Para recompilar com outra versão, ajuste org.jflac:jflac-codec em app/build.gradle.kts e execute ./gradlew assembleDebug.

## Novidades da versão 0.9.0

Em Conta → Armazenamento, Economizar espaço tenta converter novos downloads em AAC de 96 kbps no aparelho. Compactar downloads atuais processa as faixas locais uma por vez e substitui apenas arquivos menores após verificar a decodificação e a duração. A conversão perde qualidade, usa espaço temporário e depende dos codecs do aparelho. Cancelar preserva as conversões já concluídas. Para recuperar um original, desligue a opção, remova a cópia local e baixe novamente.

A biblioteca busca capas ao exibir playlists. Descobrir consulta o Aurral pelo nome do artista se a primeira imagem falhar.

## Novidades da versão 0.8.1

O visualizador combina cinco núcleos de luz na base da tela. As cores mudam gradualmente com a faixa e os versos sincronizados deslizam no modo Minimal.

## Novidades da versão 0.8.0

- Biblioteca reúne filtros, busca, capas, indicadores de download e visualização em lista ou grade. A ordem por nome se aplica aos itens já carregados.
- Toque no avatar e abra Personalização. Use o preto OLED, escolha cores independentes de fundo e destaque ou sincronize com a capa da música. O OLED preserva o fundo preto mesmo com sincronização ativa.
- No player, toque na capa para ver a letra no verso. Com marcações de tempo, o verso atual também aparece abaixo da capa e é possível tocar nas linhas para avançar ou voltar na faixa.
- Na tela cheia, os ajustes permitem escolher Tabbed (letras e fila) ou Minimal (verso central e player compacto). Chill anima as cores da capa. Beat também reage aos graves do áudio local decodificado, sem acesso ao microfone. Com reprodução em outro aparelho, o protocolo não transmite áudio e Beat usa Chill. Sem visualizador mantém o fundo preto.
- Rádio usa a faixa atual como ponto de partida e substitui as músicas seguintes ao receber recomendações. Autoplay vem desligado. Ative na fila para buscar mais músicas ao chegar à última faixa com a repetição desligada. Desativar remove as sugestões automáticas futuras da fila local e mantém as músicas manuais. Rádio e novas recomendações exigem conexão com o Aurral.

## Recursos da versão 0.7.0

- Dispositivos abre um painel na parte inferior. A linha com a marca verde indica a saída selecionada. Toque no aparelho para controlá-lo ou em Mover reprodução para substituir a fila do destino. O controle deste celular por outra sessão é opcional em Conta.
- Biblioteca → Offline abre Downloads. A grade reúne playlists, lançamentos e faixas avulsas. Álbuns inclui EPs e singles. Faixas inclui também o conteúdo das coleções. Toque no ícone de lista ou grade para mudar a visualização. Toque em Recentes ou Nome para trocar a ordenação.
- O aplicativo usa o tipo de lançamento informado pelo servidor. Quando ele falta, inclusive em downloads antigos, uma faixa indica single, duas a seis indicam EP e sete ou mais indicam álbum.
- Em Conta → Personalização, selecione Claro ou Escuro e escolha um dos nove fundos. Os gradientes usam cores da capa ou uma paleta padrão quando ela está ausente. O estilo Simple usa fundo uniforme. As preferências ficam no aparelho.

## Recursos da versão 0.6.0

- A seleção do dispositivo pausa a saída local. Com o player minimizado, tocar uma música ou adicionar à fila envia o comando ao aparelho escolhido. A tela expandida permite consultar a letra, ajustar o volume quando disponível e editar as próximas faixas.
- Ao exportar, o Android pausa antes de responder. Ao trazer a fila, verifica os caminhos de áudio e aguarda a confirmação de pausa antes de iniciar. Em caso de falha, confira a saída ativa antes de retomar. A transferência aceita faixas da biblioteca e playlists do Aurral, dentro dos limites de 1.000 entradas e 128 KiB por mensagem.
- O catálogo e o conteúdo das playlists consultadas ficam no armazenamento privado, separados do cache de navegação. A tela Offline preserva as coleções baixadas e sua ordem. O botão Baixado · remover exclui as faixas exclusivas da coleção e preserva as outras coleções e os downloads individuais registrados. A versão 0.5.0 não registrava downloads individuais sobrepostos a coleções.
- O botão Completar download permite repetir transferências incompletas. As coleções representam as músicas disponíveis no momento do download. Para atualizar uma playlist alterada no servidor, remova a cópia e baixe novamente.

## Recursos da versão 0.5.0

- Abra o álbum ou a playlist e toque em Baixar álbum ou Baixar playlist. Mantenha o app aberto até concluir. A coleção mantém a ordem e as repetições. É possível cancelar e repetir o download para completar faixas pendentes.
- Os downloads guardam capas e letras disponíveis. Repita o download da coleção para completar os arquivos de versões anteriores. O cache temporário de imagens e metadados visitados tem limite de 96 MiB. Somente áudio baixado toca sem rede.
- Quando o app detecta perda de conexão, abre a tela Offline. Use Reconectar quando o servidor estiver acessível.
- No painel remoto, escolha outra sessão da mesma conta para controlar a fila ou mover a reprodução. Confirme a substituição da fila de destino. Use a seta para baixo para continuar navegando. Para receber comandos no Android, ative a opção no painel e mantenha o app em primeiro plano.
- Tema escuro, fundo baseado na capa, fila e modo Foco para letras sincronizadas.

## Recursos da versão 0.4.0

- Tema claro inspirado na interface web do Aurral, com destaques em rosa e creme, abas de descoberta, capa centralizada e miniplayer compacto.
- O app reconhece fotos por ID do MusicBrainz, nome de arquivo de cache e URL do proxy de imagens do servidor. A disponibilidade depende dos metadados e das fontes da instância.
- Em Biblioteca → Faixas, toque em ⋮ → Salvar offline. Mantenha o aplicativo aberto até receber a confirmação. Há duas transferências simultâneas. Abra Biblioteca → Offline para consultar o espaço usado e remover cópias locais. O player usa a versão local quando disponível, inclusive ao restaurar a fila. As cópias são privadas por servidor e usuário e apagadas ao sair da conta. O envio do histórico depende da rede.
- Use o ícone de telas na barra superior ou no miniplayer para escolher o player de outra sessão da mesma conta. O painel usa o canal player-connect no WebSocket do servidor. Selecione um player que tenha uma faixa carregada. O controle inclui pausa, reprodução, faixa anterior e seguinte, posição, repetição, aleatório e volume quando disponível.

## Recursos da versão 0.3.0

- Abra Biblioteca → Playlists para filtrar listas e Flows. As faixas prontas entram na fila na ordem fornecida pelo servidor. No menu de uma faixa da biblioteca, use Adicionar à playlist para escolher uma lista editável ou criar uma. A mudança pode levar alguns segundos para aparecer no servidor.
- Abra Atividade → Fila ou Revisão para acompanhar os pedidos. O app assina os eventos de downloads e biblioteca enquanto a tela está visível. Se o proxy bloquear o WebSocket, use Atualizar. A aba Downloads mostra o histórico do servidor.
- Toque em Revisar quando sua conta tiver permissão. A prévia pausa a reprodução principal e termina ao sair da revisão. Aprovar e Rejeitar enviam decisões reais ao servidor. Rejeitar descarta o arquivo e solicita nova busca. Cancelar download exige confirmação.
- Toque no miniplayer e depois em Letra. O app busca a letra sob demanda. Para uma letra sincronizada, toque no verso para avançar ou voltar quando a faixa permitir.
- Em Atividade → Ouvidas, consulte o histórico da conta. Para faixas com mais de 30 segundos, o app tenta registrar uma audição ao atingir metade da duração ou quatro minutos, o que ocorrer primeiro. Pular trechos não aumenta o tempo ouvido. Prévias e listas com histórico desativado ficam de fora. O envio não é repetido em caso de falha.
- O serviço salva a fila local e a posição em armazenamento privado do app, sem token nem URL de áudio. Ao recriar o serviço, a fila volta pausada, com repetição e modo aleatório preservados. A ordem aleatória pode mudar. Sair da conta limpa a fila.

## Recursos anteriores

- Biblioteca com capas, faixas, artistas, álbuns e edição de favoritas. Abra um artista para ver seus álbuns e um álbum para tocar as faixas disponíveis em ordem.
- Descobrir reúne álbuns adicionados recentemente, mais ouvidos, ouvidos recentemente, uma seleção aleatória e artistas recomendados. Cada seção aparece quando há dados no servidor.
- Buscar consulta a biblioteca e o catálogo externo em paralelo. A consulta externa envia o termo digitado ao Aurral, que pode consultar provedores de metadados. Para procurar apenas na coleção, use o filtro de Biblioteca.
- Solicitar pede o álbum completo ao servidor após confirmação, dependendo das permissões da conta e dos metadados. O aviso distingue pedidos salvos de downloads enfileirados. Para salvar uma cópia no aparelho, use Salvar offline na faixa disponível na biblioteca.
- Toque no miniplayer para abrir a capa grande, avançar na faixa, alternar repetição e aleatório ou abrir a fila. No menu da faixa, use Tocar a seguir ou Adicionar à fila.

## Compilar

Use JDK 17 ou 21, Android SDK Platform 35, Build Tools 35.0.0 e Platform Tools. Configure ANDROID_HOME ou abra a pasta no Android Studio. O Gradle Wrapper verifica a distribuição 8.11.1 por SHA-256.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A versão de desenvolvimento usa a assinatura de depuração local. Ao trocar de chave, desinstalar o APK antigo apaga a sessão salva.

## GitHub Actions

A cada push em main, pull request para main ou execução manual, GitHub Actions executa os testes, lint e monta o APK de depuração. O APK fica disponível como artefato por 30 dias. Ao enviar uma tag v* para o GitHub, o mesmo fluxo valida a compilação e cria uma versão com o APK instalável e um ZIP do código-fonte. Tags com sufixo, como v0.9.1-dev, criam pré-lançamentos. Tags v0.9.1 criam versões estáveis.

```sh
git tag v0.9.1-dev
git push origin v0.9.1-dev
```

O APK do fluxo usa a chave de depuração gerada pelo Android SDK. Serve para instalação e testes. Para publicar na Play Store, configure uma chave de assinatura de versão protegida como segredo do GitHub e um build de produção.

## Licenças de terceiros

Aurral Android é dedicado ao domínio público sob a Unlicense deste repositório. O decodificador jFLAC 1.5.2 é separado e distribuído sob LGPL 2.1. O código-fonte original e a licença estão em app/src/main/assets/licenses.

## Experimentar

1. Use o endereço final do Aurral 3.4.0 com a porta e o subdiretório do proxy, sem acrescentar /api. Use HTTPS por padrão. Na rede local, informe explicitamente http:// seguido do IP privado e da porta. O app recusa redirecionamentos.
2. Se o servidor reconhecer a conta na rede local, toque em Continuar como. Caso contrário, entre com uma conta de teste ou gere um código de pareamento em uma sessão existente. A opção depende da capacidade pairing.
3. Explore as abas Biblioteca, Descobrir, Buscar e Atividade. Carregar mais acrescenta até 40 itens por vez ou 100 faixas nos detalhes de um álbum. A fila inclui os resultados já carregados quando você inicia a reprodução.
4. Toque em uma faixa para iniciar a fila com os resultados carregados. Teste pausa, avanço, retorno e busca dentro da faixa. Confira os controles na notificação e na tela bloqueada.
5. Feche e reabra o aplicativo para verificar a sessão. O botão de conta no alto da tela permite sair. Sair remove o acesso local e tenta revogar a sessão no servidor. Se estiver sem conexão, revogue-a também pelo painel do servidor.

## Rede privada

- Para domínios, o padrão é HTTPS. Caso o Android não resolva o nome privado, mantenha a URL HTTPS e use DNS manual com o IPv4 privado do proxy que termina a conexão TLS, sem porta. O nome do certificado precisa corresponder ao domínio. Este APK de depuração também aceita autoridades certificadoras instaladas pelo usuário no Android.
- Em HTTP, senha, token e áudio trafegam sem criptografia. Prefira HTTPS. Se for testar HTTP, use uma rede isolada de confiança e pareamento. O pareamento evita transmitir a senha, mas a sessão continua sem proteção de transporte.
- A configuração de rede do Android não permite especificar sub-redes por CIDR. O cliente OkHttp compartilhado aplica a restrição de HTTP a IPv4 privado, faixa compartilhada de VPN (100.64.0.0/10) e loopback antes de abrir a conexão. Não há troca automática de HTTPS para HTTP. A restrição deve ser mantida para todo cliente HTTP futuro.

## Organização

- AurralApi normaliza endereços, verifica compatibilidade e executa chamadas canceláveis. A senha só é usada no login.
- SessionStore cifra o token e a identificação da conta com AES-GCM e chave protegida pelo Android Keystore.
- LibraryModel coordena sessão, navegação e busca com atraso de 300 ms. Catalog interpreta os resultados. Library, Discover e NowPlaying apresentam o estado. Artwork usa Coil com cache em memória por sessão e cache privado em disco, aceita apenas URLs permitidas do servidor e exibe o ícone do aplicativo quando a imagem falta.
- PlaybackService mantém o ExoPlayer e a MediaSession. A autorização de áudio é restrita às URLs de streaming da biblioteca, playlists e prévias no servidor conectado. PlaybackJournal acompanha a fila e o tempo ouvido. MusicApi concentra as novas rotas do servidor.
- Os testes de rede usam MockWebServer. BrowseUiTest exercita a interface Compose em Android 15 simulado pelo Robolectric. A primeira execução baixa as dependências de teste. Nenhuma credencial real é necessária.

## Limites da versão

Android 8 ou superior, interface em português, uma sessão por vez. Ainda não há OIDC direto, edição de Flows ou Android Auto. A disponibilidade das letras e do histórico depende do servidor.

Antes de distribuir, validar em dispositivo físico e servidor 3.4.0, incluindo transições de rede, sessão revogada, remoção de fones, chamadas, formatos de áudio, consumo de bateria e acessibilidade. Esta compilação é para testes internos.
