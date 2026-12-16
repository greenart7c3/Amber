{
  description = "Amber - Nostr event signer (Desktop and CLI)";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  };

  outputs =
    { self, nixpkgs }:
    let
      supportedSystems = [
        "x86_64-linux"
        "aarch64-linux"
      ];
      forAllSystems = nixpkgs.lib.genAttrs supportedSystems;
      pkgsFor = system: nixpkgs.legacyPackages.${system};
      mkAmber = pkgs: pkgs.callPackage ./nix/packages.nix { };
    in
    {
      packages = forAllSystems (
        system:
        let
          amberPkgs = mkAmber (pkgsFor system);
        in
        {
          inherit (amberPkgs) amber-desktop amber-cli;
          default = amberPkgs.amber;
        }
      );

      apps = forAllSystems (
        system:
        let
          pkgs = self.packages.${system};
        in
        {
          default = {
            type = "app";
            program = "${pkgs.amber-desktop}/bin/amber-desktop";
            meta = pkgs.amber-desktop.meta;
          };
          amber-desktop = {
            type = "app";
            program = "${pkgs.amber-desktop}/bin/amber-desktop";
            meta = pkgs.amber-desktop.meta;
          };
          amber-cli = {
            type = "app";
            program = "${pkgs.amber-cli}/bin/amber";
            meta = pkgs.amber-cli.meta;
          };
        }
      );

      overlays.default = final: _prev:
        let
          amberPkgs = mkAmber final;
        in
        {
          inherit (amberPkgs) amber amber-desktop amber-cli;
        };

      devShells = forAllSystems (
        system:
        let
          amberPkgs = mkAmber (pkgsFor system);
        in
        {
          default = amberPkgs.devShell;
        }
      );

      checks = forAllSystems (
        system:
        let
          amberPkgs = mkAmber (pkgsFor system);
        in
        amberPkgs.checks
      );
    };
}
